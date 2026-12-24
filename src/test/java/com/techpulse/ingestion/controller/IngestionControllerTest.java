package com.techpulse.ingestion.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.techpulse.ingestion.dto.IngestionResult;
import com.techpulse.ingestion.service.NewsIngestionService;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IngestionControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private NewsIngestionService newsIngestionService;

    @Test
    void healthAndRootEndpointsArePublicAndSafe() throws Exception {
        when(newsIngestionService.isDatabaseHealthy()).thenReturn(true);
        when(newsIngestionService.getArticleCount()).thenReturn(42L);

        mockMvc.perform(get("/"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.service").value("news-ingestion-service"))
            .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/api/ingestion/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"))
            .andExpect(jsonPath("$.database").value("UP"))
            .andExpect(jsonPath("$.totalArticles").value(42));
    }

    @Test
    void fetchReturnsAppropriateStatusForSuccessAndRateLimit() throws Exception {
        when(newsIngestionService.fetchAndStoreArticles()).thenReturn(
            new IngestionResult("SUCCESS", 10, 4, 6, 0, false, null, "Done", OffsetDateTime.now(ZoneOffset.UTC)));

        mockMvc.perform(post("/api/ingestion/fetch"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.savedCount").value(4))
            .andExpect(jsonPath("$.skippedCount").value(6));

        when(newsIngestionService.fetchAndStoreArticles()).thenReturn(
            new IngestionResult("RATE_LIMITED", 0, 0, 0, 0, true, 60L, "Rate limited", OffsetDateTime.now(ZoneOffset.UTC)));

        mockMvc.perform(post("/api/ingestion/fetch"))
            .andExpect(status().isTooManyRequests())
            .andExpect(jsonPath("$.rateLimited").value(true));
    }
}
