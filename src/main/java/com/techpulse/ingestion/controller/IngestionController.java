package com.techpulse.ingestion.controller;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.techpulse.ingestion.dto.IngestionResult;
import com.techpulse.ingestion.model.Article;
import com.techpulse.ingestion.service.NewsIngestionService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/ingestion")
@Tag(name = "Ingestion", description = "News ingestion pipeline triggers, health, and status")
public class IngestionController {

    private final NewsIngestionService newsIngestionService;
    private final boolean schedulerEnabled;

    public IngestionController(
            NewsIngestionService newsIngestionService,
            @Value("${ingestion.scheduler.enabled:true}") boolean schedulerEnabled) {
        this.newsIngestionService = newsIngestionService;
        this.schedulerEnabled = schedulerEnabled;
    }

    @Operation(summary = "Service and database health check")
    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        boolean dbUp = newsIngestionService.isDatabaseHealthy();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", dbUp ? "UP" : "DEGRADED");
        body.put("service", "news-ingestion-service");
        body.put("database", dbUp ? "UP" : "DOWN");
        body.put("schedulerEnabled", schedulerEnabled);
        body.put("checkedAt", OffsetDateTime.now(ZoneOffset.UTC).toString());
        if (dbUp) {
            body.put("totalArticles", newsIngestionService.getArticleCount());
        }
        return ResponseEntity.status(dbUp ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    @Operation(summary = "Latest ingestion run status and metrics")
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("running", newsIngestionService.isRunning());
        body.put("schedulerEnabled", schedulerEnabled);
        body.put("totalArticles", newsIngestionService.getArticleCount());
        body.put("lastResult", newsIngestionService.getLastResult().orElse(null));
        return ResponseEntity.ok(body);
    }

    @Operation(summary = "List all ingested articles")
    @GetMapping("/articles")
    public ResponseEntity<List<Article>> getArticles() {
        return ResponseEntity.ok(newsIngestionService.getAllArticles());
    }

    @Operation(summary = "List ingested articles with pagination and sorting")
    @GetMapping("/articles/paged")
    public ResponseEntity<Page<Article>> getArticlesPaged(
            @PageableDefault(size = 20, sort = "publishedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(newsIngestionService.getArticles(pageable));
    }

    @Operation(summary = "Trigger NewsAPI article ingestion")
    @PostMapping("/fetch")
    public ResponseEntity<IngestionResult> fetchNews() {
        IngestionResult result = newsIngestionService.fetchAndStoreArticles();
        HttpStatus status = switch (result.getStatus()) {
            case "RATE_LIMITED" -> HttpStatus.TOO_MANY_REQUESTS;
            case "CONFIG_ERROR", "AUTH_ERROR", "UPSTREAM_ERROR" -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.OK;
        };
        return ResponseEntity.status(status).body(result);
    }
}
