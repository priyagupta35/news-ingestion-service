package com.techpulse.ingestion.dto;

import java.time.OffsetDateTime;

/**
 * Structured summary of a single news ingestion execution.
 */
public class IngestionResult {

    private String status;
    private int fetchedCount;
    private int savedCount;
    private int skippedCount;
    private int failedCount;
    private boolean rateLimited;
    private Long retryAfterSeconds;
    private String message;
    private OffsetDateTime executedAt;

    public IngestionResult() {}

    public IngestionResult(
            String status,
            int fetchedCount,
            int savedCount,
            int skippedCount,
            int failedCount,
            boolean rateLimited,
            Long retryAfterSeconds,
            String message,
            OffsetDateTime executedAt) {
        this.status = status;
        this.fetchedCount = fetchedCount;
        this.savedCount = savedCount;
        this.skippedCount = skippedCount;
        this.failedCount = failedCount;
        this.rateLimited = rateLimited;
        this.retryAfterSeconds = retryAfterSeconds;
        this.message = message;
        this.executedAt = executedAt;
    }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public int getFetchedCount() { return fetchedCount; }
    public void setFetchedCount(int fetchedCount) { this.fetchedCount = fetchedCount; }

    public int getSavedCount() { return savedCount; }
    public void setSavedCount(int savedCount) { this.savedCount = savedCount; }

    public int getSkippedCount() { return skippedCount; }
    public void setSkippedCount(int skippedCount) { this.skippedCount = skippedCount; }

    public int getFailedCount() { return failedCount; }
    public void setFailedCount(int failedCount) { this.failedCount = failedCount; }

    public boolean isRateLimited() { return rateLimited; }
    public void setRateLimited(boolean rateLimited) { this.rateLimited = rateLimited; }

    public Long getRetryAfterSeconds() { return retryAfterSeconds; }
    public void setRetryAfterSeconds(Long retryAfterSeconds) { this.retryAfterSeconds = retryAfterSeconds; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public OffsetDateTime getExecutedAt() { return executedAt; }
    public void setExecutedAt(OffsetDateTime executedAt) { this.executedAt = executedAt; }
}
