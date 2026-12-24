package com.techpulse.ingestion.service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import com.techpulse.ingestion.dto.IngestionResult;
import com.techpulse.ingestion.dto.NewsApiResponse;
import com.techpulse.ingestion.dto.NewsArticleDto;
import com.techpulse.ingestion.model.Article;
import com.techpulse.ingestion.model.Category;
import com.techpulse.ingestion.model.Source;
import com.techpulse.ingestion.repository.ArticleRepository;
import com.techpulse.ingestion.repository.CategoryRepository;
import com.techpulse.ingestion.repository.SourceRepository;

/**
 * Orchestrates scheduled and on-demand news ingestion from NewsAPI into the shared PostgreSQL database.
 */
@Service
public class NewsIngestionService {

    private static final Logger logger = LogManager.getLogger(NewsIngestionService.class);
    private static final int MAX_TITLE_LENGTH = 255;
    private static final int MAX_URL_LENGTH = 2000;
    private static final int MAX_AUTHOR_LENGTH = 255;
    private static final String REMOVED_MARKER = "[Removed]";

    private final ArticleRepository articleRepository;
    private final CategoryRepository categoryRepository;
    private final SourceRepository sourceRepository;
    private final RestTemplate restTemplate;

    private final String newsApiKey;
    private final String newsApiUrl;
    private final String country;
    private final String category;
    private final int pageSize;
    private final String defaultCategoryName;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicReference<IngestionResult> lastResult = new AtomicReference<>();

    public NewsIngestionService(
            ArticleRepository articleRepository,
            CategoryRepository categoryRepository,
            SourceRepository sourceRepository,
            RestTemplate restTemplate,
            @Value("${newsapi.key:}") String newsApiKey,
            @Value("${newsapi.url:https://newsapi.org/v2/top-headlines}") String newsApiUrl,
            @Value("${newsapi.country:us}") String country,
            @Value("${newsapi.category:technology}") String category,
            @Value("${newsapi.page-size:25}") int pageSize,
            @Value("${ingestion.default-category:Technology}") String defaultCategoryName) {
        this.articleRepository = articleRepository;
        this.categoryRepository = categoryRepository;
        this.sourceRepository = sourceRepository;
        this.restTemplate = restTemplate;
        this.newsApiKey = newsApiKey != null ? newsApiKey.trim() : "";
        this.newsApiUrl = newsApiUrl != null ? newsApiUrl.trim() : "";
        this.country = country != null ? country.trim() : "us";
        this.category = category != null ? category.trim() : "technology";
        this.pageSize = Math.max(1, Math.min(pageSize, 100));
        this.defaultCategoryName = (defaultCategoryName != null && !defaultCategoryName.isBlank())
            ? defaultCategoryName.trim() : "Technology";
    }

    @Scheduled(
        fixedRateString = "${ingestion.scheduler.fixed-rate-ms:1800000}",
        initialDelayString = "${ingestion.scheduler.initial-delay-ms:15000}"
    )
    public void scheduledIngestion() {
        fetchAndStoreArticles();
    }

    /**
     * Fetches headlines from NewsAPI, validates and deduplicates them, and stores new articles.
     */
    public IngestionResult fetchAndStoreArticles() {
        if (!running.compareAndSet(false, true)) {
            logger.info("Skipping ingestion trigger because another ingestion run is already in progress");
            return new IngestionResult(
                "SKIPPED", 0, 0, 0, 0, false, null,
                "Ingestion already in progress",
                OffsetDateTime.now(ZoneOffset.UTC));
        }

        try {
            IngestionResult result = executeIngestion();
            lastResult.set(result);
            return result;
        } finally {
            running.set(false);
        }
    }

    private IngestionResult executeIngestion() {
        OffsetDateTime startedAt = OffsetDateTime.now(ZoneOffset.UTC);

        if (newsApiKey.isBlank() || "your_newsapi_key_here".equalsIgnoreCase(newsApiKey)) {
            logger.warn("News ingestion skipped: newsapi.key is not configured");
            return new IngestionResult(
                "CONFIG_ERROR", 0, 0, 0, 0, false, null,
                "NewsAPI key is not configured", startedAt);
        }

        if (newsApiUrl.isBlank()) {
            logger.warn("News ingestion skipped: newsapi.url is not configured");
            return new IngestionResult(
                "CONFIG_ERROR", 0, 0, 0, 0, false, null,
                "NewsAPI URL is not configured", startedAt);
        }

        URI targetUri;
        try {
            targetUri = buildSanitizedUri();
        } catch (IllegalArgumentException ex) {
            logger.error("Invalid newsapi.url configuration: {}", ex.getMessage());
            return new IngestionResult(
                "CONFIG_ERROR", 0, 0, 0, 0, false, null,
                "NewsAPI URL is invalid", startedAt);
        }

        logger.info("Starting NewsAPI ingestion from {}://{}{}",
            targetUri.getScheme(), targetUri.getHost(), targetUri.getPath());

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Api-Key", newsApiKey);
        headers.set("Accept", "application/json");
        HttpEntity<Void> requestEntity = new HttpEntity<>(headers);

        NewsApiResponse apiResponse;
        try {
            ResponseEntity<NewsApiResponse> responseEntity = restTemplate.exchange(
                targetUri, HttpMethod.GET, requestEntity, NewsApiResponse.class);
            apiResponse = responseEntity.getBody();
        } catch (HttpClientErrorException.TooManyRequests ex) {
            Long retryAfter = parseRetryAfterSeconds(ex.getResponseHeaders());
            logger.warn("NewsAPI rate limit exceeded (HTTP 429). Retry-After={}s", retryAfter);
            return new IngestionResult(
                "RATE_LIMITED", 0, 0, 0, 0, true, retryAfter,
                "NewsAPI rate limit exceeded", startedAt);
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden ex) {
            logger.error("NewsAPI rejected authentication (HTTP {})", ex.getStatusCode().value());
            return new IngestionResult(
                "AUTH_ERROR", 0, 0, 0, 0, false, null,
                "NewsAPI authentication failed", startedAt);
        } catch (HttpStatusCodeException ex) {
            logger.error("NewsAPI returned HTTP error {}: {}", ex.getStatusCode().value(), ex.getStatusText());
            return new IngestionResult(
                "UPSTREAM_ERROR", 0, 0, 0, 0, false, null,
                "NewsAPI returned HTTP " + ex.getStatusCode().value(), startedAt);
        } catch (ResourceAccessException ex) {
            logger.error("NewsAPI request failed due to connectivity/timeout: {}", ex.getMessage());
            return new IngestionResult(
                "UPSTREAM_ERROR", 0, 0, 0, 0, false, null,
                "Could not reach NewsAPI", startedAt);
        } catch (Exception ex) {
            logger.error("Unexpected error while calling NewsAPI: {}", ex.getMessage(), ex);
            return new IngestionResult(
                "UPSTREAM_ERROR", 0, 0, 0, 0, false, null,
                "Unexpected error calling NewsAPI", startedAt);
        }

        if (apiResponse == null) {
            logger.warn("NewsAPI returned an empty response body");
            return new IngestionResult(
                "UPSTREAM_ERROR", 0, 0, 0, 0, false, null,
                "NewsAPI returned an empty response", startedAt);
        }

        if ("error".equalsIgnoreCase(apiResponse.getStatus())) {
            boolean rateLimited = "rateLimited".equalsIgnoreCase(apiResponse.getCode());
            logger.error("NewsAPI returned error status (code={}): {}",
                apiResponse.getCode(), apiResponse.getMessage());
            return new IngestionResult(
                rateLimited ? "RATE_LIMITED" : "UPSTREAM_ERROR",
                0, 0, 0, 0, rateLimited, null,
                apiResponse.getMessage() != null ? apiResponse.getMessage() : "NewsAPI error",
                startedAt);
        }

        List<NewsArticleDto> articles = apiResponse.getArticles();
        if (articles == null || articles.isEmpty()) {
            logger.info("NewsAPI returned 0 articles");
            return new IngestionResult(
                "SUCCESS", 0, 0, 0, 0, false, null,
                "No articles returned by NewsAPI", startedAt);
        }

        Category defaultCategory = findOrCreateCategory(defaultCategoryName);
        Set<String> seenHashesInBatch = new HashSet<>();
        int savedCount = 0;
        int skippedCount = 0;
        int failedCount = 0;

        for (NewsArticleDto dto : articles) {
            if (dto == null) {
                skippedCount++;
                continue;
            }

            String title = normalizeTitle(dto.getTitle());
            String url = normalizeHttpUrl(dto.getUrl());
            if (title == null || url == null) {
                skippedCount++;
                continue;
            }

            String urlHash = sha256Hex(url);
            if (!seenHashesInBatch.add(urlHash)) {
                skippedCount++;
                continue;
            }

            if (articleRepository.existsByUrlHash(urlHash) || articleRepository.existsByUrl(url)) {
                skippedCount++;
                continue;
            }

            String sourceName = (dto.getSource() != null && dto.getSource().getName() != null
                    && !dto.getSource().getName().isBlank())
                ? truncate(dto.getSource().getName().trim(), 255)
                : "Unknown";
            Source source = findOrCreateSource(sourceName);

            Article article = new Article();
            article.setTitle(title);
            article.setSummary(normalizeSummary(dto.getDescription()));
            article.setUrl(url);
            article.setUrlHash(urlHash);
            article.setImageUrl(normalizeHttpUrl(dto.getUrlToImage()));
            article.setAuthor(normalizeAuthor(dto.getAuthor()));
            article.setPublishedAt(parseUtcDateTime(dto.getPublishedAt()));
            article.setSource(source);
            article.setCategory(defaultCategory);
            article.setType("EXTERNAL");
            article.setStatus("APPROVED");

            try {
                articleRepository.save(article);
                savedCount++;
            } catch (DataIntegrityViolationException dupEx) {
                logger.debug("Duplicate article caught by DB constraint for urlHash={}", urlHash);
                skippedCount++;
            } catch (Exception saveEx) {
                logger.warn("Failed to persist article '{}': {}", title, saveEx.getMessage());
                failedCount++;
            }
        }

        logger.info("Ingestion complete: fetched={}, saved={}, skipped={}, failed={}",
            articles.size(), savedCount, skippedCount, failedCount);

        return new IngestionResult(
            "SUCCESS",
            articles.size(),
            savedCount,
            skippedCount,
            failedCount,
            false,
            null,
            String.format("Processed %d articles (%d saved, %d skipped, %d failed)",
                articles.size(), savedCount, skippedCount, failedCount),
            startedAt);
    }

    URI buildSanitizedUri() {
        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(newsApiUrl);
        // Strip legacy empty/inline apiKey query param so secrets stay out of URLs and logs
        builder.replaceQueryParam("apiKey");

        URI parsed = builder.build().toUri();
        String existingQuery = parsed.getRawQuery() != null ? parsed.getRawQuery() : "";
        if (!existingQuery.contains("country=") && !country.isBlank()) {
            builder.queryParam("country", country);
        }
        if (!existingQuery.contains("category=") && !category.isBlank()) {
            builder.queryParam("category", category);
        }
        if (!existingQuery.contains("pageSize=")) {
            builder.queryParam("pageSize", pageSize);
        }
        return builder.build(true).toUri();
    }

    private Category findOrCreateCategory(String name) {
        return categoryRepository.findFirstByNameIgnoreCase(name)
            .orElseGet(() -> {
                try {
                    return categoryRepository.save(new Category(name));
                } catch (DataIntegrityViolationException ex) {
                    return categoryRepository.findFirstByNameIgnoreCase(name).orElse(null);
                }
            });
    }

    private Source findOrCreateSource(String sourceName) {
        return sourceRepository.findFirstByNameIgnoreCase(sourceName)
            .orElseGet(() -> {
                try {
                    return sourceRepository.save(new Source(sourceName, "", "Unknown"));
                } catch (DataIntegrityViolationException ex) {
                    return sourceRepository.findFirstByNameIgnoreCase(sourceName)
                        .orElseThrow(() -> ex);
                }
            });
    }

    LocalDateTime parseUtcDateTime(String dateString) {
        if (dateString == null || dateString.isBlank()) {
            return LocalDateTime.now(ZoneOffset.UTC);
        }
        String trimmed = dateString.trim();
        try {
            return OffsetDateTime.parse(trimmed, DateTimeFormatter.ISO_DATE_TIME)
                .withOffsetSameInstant(ZoneOffset.UTC)
                .toLocalDateTime();
        } catch (Exception ignored) {
        }
        try {
            return LocalDateTime.ofInstant(Instant.parse(trimmed), ZoneOffset.UTC);
        } catch (Exception ignored) {
        }
        try {
            return LocalDateTime.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (Exception ex) {
            logger.warn("Could not parse publishedAt timestamp '{}'; defaulting to current UTC time", trimmed);
            return LocalDateTime.now(ZoneOffset.UTC);
        }
    }

    private Long parseRetryAfterSeconds(HttpHeaders headers) {
        if (headers == null) {
            return null;
        }
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String normalizeTitle(String rawTitle) {
        if (rawTitle == null) {
            return null;
        }
        String trimmed = rawTitle.trim();
        if (trimmed.isEmpty() || REMOVED_MARKER.equalsIgnoreCase(trimmed)) {
            return null;
        }
        return truncate(trimmed, MAX_TITLE_LENGTH);
    }

    private String normalizeSummary(String rawDescription) {
        if (rawDescription == null) {
            return null;
        }
        String trimmed = rawDescription.trim();
        if (trimmed.isEmpty() || REMOVED_MARKER.equalsIgnoreCase(trimmed)) {
            return null;
        }
        return trimmed;
    }

    private String normalizeAuthor(String rawAuthor) {
        if (rawAuthor == null) {
            return null;
        }
        String trimmed = rawAuthor.trim();
        if (trimmed.isEmpty() || REMOVED_MARKER.equalsIgnoreCase(trimmed)) {
            return null;
        }
        return truncate(trimmed, MAX_AUTHOR_LENGTH);
    }

    private String normalizeHttpUrl(String rawUrl) {
        if (rawUrl == null) {
            return null;
        }
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_URL_LENGTH) {
            return null;
        }
        String lower = trimmed.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return null;
        }
        try {
            URI uri = URI.create(trimmed);
            if (uri.getHost() == null || uri.getHost().isBlank()) {
                return null;
            }
            return trimmed;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private String truncate(String value, int maxLen) {
        if (value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, Math.max(0, maxLen - 3)) + "...";
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    public List<Article> getAllArticles() {
        return articleRepository.findAll();
    }

    public Page<Article> getArticles(Pageable pageable) {
        return articleRepository.findAll(pageable);
    }

    public long getArticleCount() {
        return articleRepository.count();
    }

    public boolean isDatabaseHealthy() {
        try {
            articleRepository.count();
            return true;
        } catch (Exception ex) {
            logger.error("Database health check failed: {}", ex.getMessage());
            return false;
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    public Optional<IngestionResult> getLastResult() {
        return Optional.ofNullable(lastResult.get());
    }
}
