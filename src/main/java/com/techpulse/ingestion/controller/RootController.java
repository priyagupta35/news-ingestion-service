package com.techpulse.ingestion.controller;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RootController {

    @GetMapping("/")
    public ResponseEntity<Map<String, String>> home() {
        Map<String, String> info = new LinkedHashMap<>();
        info.put("service", "news-ingestion-service");
        info.put("status", "UP");
        info.put("healthEndpoint", "/api/ingestion/health");
        info.put("docsEndpoint", "/swagger-ui.html");
        return ResponseEntity.ok(info);
    }
}
