package com.techpulse.ingestion.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import com.techpulse.ingestion.model.Article;
import com.techpulse.ingestion.model.Category;
import com.techpulse.ingestion.model.Source;
import com.techpulse.ingestion.service.NewsIngestionService;

@DataJpaTest
@ActiveProfiles("test")
class ArticleRepositoryIntegrationTest {

    @Autowired
    private ArticleRepository articleRepository;

    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private SourceRepository sourceRepository;

    @Test
    void enforcesUniqueUrlHashAndLookupMethods() {
        Category cat = categoryRepository.save(new Category("Technology"));
        Source src = sourceRepository.save(new Source("Wired", "https://wired.com", "US"));

        String url = "https://wired.com/story/ai-hardware";
        String hash = NewsIngestionService.sha256Hex(url);

        Article a1 = new Article();
        a1.setTitle("AI Hardware Advances");
        a1.setSummary("Summary text");
        a1.setUrl(url);
        a1.setUrlHash(hash);
        a1.setPublishedAt(LocalDateTime.of(2026, 12, 19, 10, 0));
        a1.setCategory(cat);
        a1.setSource(src);
        a1.setType("EXTERNAL");
        a1.setStatus("APPROVED");
        articleRepository.saveAndFlush(a1);

        assertTrue(articleRepository.existsByUrl(url));
        assertTrue(articleRepository.existsByUrlHash(hash));
        assertEquals(1L, articleRepository.countByStatus("APPROVED"));
        assertTrue(categoryRepository.findFirstByNameIgnoreCase("technology").isPresent());
        assertTrue(sourceRepository.findFirstByNameIgnoreCase("wired").isPresent());

        Article duplicate = new Article();
        duplicate.setTitle("Duplicate");
        duplicate.setUrl(url);
        duplicate.setUrlHash(hash);
        duplicate.setType("EXTERNAL");
        duplicate.setStatus("APPROVED");

        assertThrows(DataIntegrityViolationException.class, () -> articleRepository.saveAndFlush(duplicate));
    }
}
