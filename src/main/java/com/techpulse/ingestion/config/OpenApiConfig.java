package com.techpulse.ingestion.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;

/**
 * OpenAPI / Swagger configuration for the News Ingestion Service.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI ingestionOpenApi() {
        return new OpenAPI()
            .info(new Info()
                .title("TechPulse News Ingestion Service API")
                .version("1.0.0")
                .description("Scheduled and on-demand NewsAPI ingestion pipeline persisting normalized articles into Neon PostgreSQL."));
    }
}
