package com.techpulse.ingestion.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import com.techpulse.ingestion.dto.IngestionResult;
import com.techpulse.ingestion.dto.NewsApiResponse;
import com.techpulse.ingestion.dto.NewsArticleDto;
import com.techpulse.ingestion.dto.NewsSourceDto;
import com.techpulse.ingestion.model.Article;
import com.techpulse.ingestion.model.Category;
import com.techpulse.ingestion.model.Source;
import com.techpulse.ingestion.repository.ArticleRepository;
import com.techpulse.ingestion.repository.CategoryRepository;
import com.techpulse.ingestion.repository.SourceRepository;

@ExtendWith(MockitoExtension.class)
class NewsIngestionServiceTest {

    @Mock
    private ArticleRepository articleRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private SourceRepository sourceRepository;
    @Mock
    private RestTemplate restTemplate;

    private NewsIngestionService service;

    @BeforeEach
    void setUp() {
        service = new NewsIngestionService(
            articleRepository,
            categoryRepository,
            sourceRepository,
            restTemplate,
            "my-test-api-key",
            "https://newsapi.org/v2/top-headlines?country=us&category=technology&apiKey=",
            "us",
            "technology",
            25,
            "Technology");

        lenient().when(categoryRepository.findFirstByNameIgnoreCase("Technology"))
            .thenReturn(Optional.of(new Category("Technology")));
        lenient().when(sourceRepository.findFirstByNameIgnoreCase(any()))
            .thenReturn(Optional.of(new Source("TechCrunch", "", "Unknown")));
    }

    @Test
    void sanitizesLegacyApiKeyQueryParamAndSendsHeader() {
        URI uri = service.buildSanitizedUri();
        assertFalse(uri.toString().contains("apiKey="));
        assertFalse(uri.toString().contains("my-test-api-key"));
        assertTrue(uri.toString().contains("country=us"));
        assertTrue(uri.toString().contains("category=technology"));
    }

    @Test
    void ingestsValidArticlesDeduplicatesAndNormalizesUtcTimestamps() {
        NewsArticleDto valid = articleDto(
            "Google releases Pixel security patch",
            "Fixes critical zero-day vulnerability.",
            "https://example.com/pixel-security",
            "https://cdn.example.com/pixel.jpg",
            "Jane Doe",
            "2026-12-19T14:30:00+05:30",
            "TechCrunch");

        NewsArticleDto duplicateInBatch = articleDto(
            "Duplicate Pixel story",
            "Same URL",
            "https://example.com/pixel-security",
            null,
            null,
            "2026-12-19T09:00:00Z",
            "TechCrunch");

        NewsArticleDto removed = articleDto(
            "[Removed]",
            "[Removed]",
            "https://example.com/removed",
            null,
            null,
            "2026-12-19T09:00:00Z",
            "Unknown");

        NewsArticleDto invalidUrl = articleDto(
            "Invalid URL story",
            "Missing scheme",
            "ftp://invalid.example.com/file",
            null,
            null,
            null,
            null);

        NewsArticleDto alreadyStored = articleDto(
            "Already in DB",
            null,
            "https://example.com/already-stored",
            "not-a-valid-image-url",
            null,
            "2026-12-19T10:00:00Z",
            "The Verge");

        NewsApiResponse apiResponse = new NewsApiResponse();
        apiResponse.setStatus("ok");
        apiResponse.setArticles(List.of(valid, duplicateInBatch, removed, invalidUrl, alreadyStored));

        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(NewsApiResponse.class)))
            .thenReturn(ResponseEntity.ok(apiResponse));
        when(articleRepository.existsByUrlHash(NewsIngestionService.sha256Hex("https://example.com/pixel-security")))
            .thenReturn(false);
        when(articleRepository.existsByUrl("https://example.com/pixel-security")).thenReturn(false);
        when(articleRepository.existsByUrlHash(NewsIngestionService.sha256Hex("https://example.com/already-stored")))
            .thenReturn(true);
        when(articleRepository.save(any(Article.class))).thenAnswer(inv -> inv.getArgument(0));

        IngestionResult result = service.fetchAndStoreArticles();

        assertEquals("SUCCESS", result.getStatus());
        assertEquals(5, result.getFetchedCount());
        assertEquals(1, result.getSavedCount());
        assertEquals(4, result.getSkippedCount());
        assertEquals(0, result.getFailedCount());

        ArgumentCaptor<HttpEntity<?>> entityCaptor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(any(URI.class), eq(HttpMethod.GET), entityCaptor.capture(), eq(NewsApiResponse.class));
        assertEquals("my-test-api-key", entityCaptor.getValue().getHeaders().getFirst("X-Api-Key"));

        ArgumentCaptor<Article> savedCaptor = ArgumentCaptor.forClass(Article.class);
        verify(articleRepository, times(1)).save(savedCaptor.capture());
        Article saved = savedCaptor.getValue();
        assertEquals("Google releases Pixel security patch", saved.getTitle());
        assertEquals(LocalDateTime.of(2026, 12, 19, 9, 0, 0), saved.getPublishedAt());
        assertEquals("APPROVED", saved.getStatus());
        assertEquals("EXTERNAL", saved.getType());
        assertEquals("https://cdn.example.com/pixel.jpg", saved.getImageUrl());
        assertNotNull(saved.getUrlHash());
    }

    @Test
    void handlesDatabaseConstraintViolationWithoutAbortingBatch() {
        NewsArticleDto first = articleDto("Story 1", "Desc 1", "https://example.com/1",
            null, null, "2026-12-19T10:00:00Z", "TechCrunch");
        NewsArticleDto second = articleDto("Story 2", "Desc 2", "https://example.com/2",
            null, null, "2026-12-19T11:00:00Z", "TechCrunch");

        NewsApiResponse response = new NewsApiResponse();
        response.setStatus("ok");
        response.setArticles(List.of(first, second));

        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(NewsApiResponse.class)))
            .thenReturn(ResponseEntity.ok(response));
        when(articleRepository.existsByUrlHash(any())).thenReturn(false);
        when(articleRepository.existsByUrl(any())).thenReturn(false);
        when(articleRepository.save(any(Article.class)))
            .thenThrow(new DataIntegrityViolationException("duplicate key"))
            .thenAnswer(inv -> inv.getArgument(0));

        IngestionResult result = service.fetchAndStoreArticles();

        assertEquals("SUCCESS", result.getStatus());
        assertEquals(1, result.getSavedCount());
        assertEquals(1, result.getSkippedCount());
    }

    @Test
    void handlesRateLimitHttp429WithRetryAfter() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, "120");
        HttpClientErrorException tooMany = HttpClientErrorException.create(
            HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", headers, new byte[0], StandardCharsets.UTF_8);

        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(NewsApiResponse.class)))
            .thenThrow(tooMany);

        IngestionResult result = service.fetchAndStoreArticles();

        assertEquals("RATE_LIMITED", result.getStatus());
        assertTrue(result.isRateLimited());
        assertEquals(120L, result.getRetryAfterSeconds());
        verify(articleRepository, never()).save(any());
    }

    @Test
    void handlesNewsApiErrorPayloadAndTimeouts() {
        NewsApiResponse errorResp = new NewsApiResponse();
        errorResp.setStatus("error");
        errorResp.setCode("rateLimited");
        errorResp.setMessage("You have made too many requests recently.");

        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(NewsApiResponse.class)))
            .thenReturn(ResponseEntity.ok(errorResp));

        IngestionResult rateLimited = service.fetchAndStoreArticles();
        assertEquals("RATE_LIMITED", rateLimited.getStatus());
        assertTrue(rateLimited.isRateLimited());

        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(NewsApiResponse.class)))
            .thenThrow(new ResourceAccessException("Read timed out"));

        IngestionResult timeout = service.fetchAndStoreArticles();
        assertEquals("UPSTREAM_ERROR", timeout.getStatus());
        assertFalse(timeout.isRateLimited());
    }

    @Test
    void skipsWhenApiKeyMissing() {
        NewsIngestionService unconfigured = new NewsIngestionService(
            articleRepository, categoryRepository, sourceRepository, restTemplate,
            "", "https://newsapi.org/v2/top-headlines", "us", "technology", 25, "Technology");

        IngestionResult result = unconfigured.fetchAndStoreArticles();
        assertEquals("CONFIG_ERROR", result.getStatus());
        assertNull(result.getRetryAfterSeconds());
        verify(restTemplate, never()).exchange(any(URI.class), any(), any(), eq(NewsApiResponse.class));
    }

    private NewsArticleDto articleDto(
            String title,
            String description,
            String url,
            String imageUrl,
            String author,
            String publishedAt,
            String sourceName) {
        NewsArticleDto dto = new NewsArticleDto();
        dto.setTitle(title);
        dto.setDescription(description);
        dto.setUrl(url);
        dto.setUrlToImage(imageUrl);
        dto.setAuthor(author);
        dto.setPublishedAt(publishedAt);
        if (sourceName != null) {
            NewsSourceDto src = new NewsSourceDto();
            src.setName(sourceName);
            dto.setSource(src);
        }
        return dto;
    }
}
