package com.techpulse.ingestion.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

/**
 * Application-level bean configuration for the News Ingestion Service.
 */
@Configuration
public class AppConfig {

    @Bean
    public RestTemplate restTemplate(
            @Value("${ingestion.http.connect-timeout-ms:5000}") int connectTimeoutMs,
            @Value("${ingestion.http.read-timeout-ms:10000}") int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeoutMs);
        factory.setReadTimeout(readTimeoutMs);
        return new RestTemplate(factory);
    }
}
