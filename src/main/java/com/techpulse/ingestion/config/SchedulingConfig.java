package com.techpulse.ingestion.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables scheduled news ingestion unless explicitly disabled via configuration.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "ingestion.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
