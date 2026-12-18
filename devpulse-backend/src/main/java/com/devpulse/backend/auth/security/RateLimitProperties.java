package com.devpulse.backend.auth.security;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for PostgreSQL-backed API rate limiting.
 */
@Validated
@ConfigurationProperties(prefix = "app.rate-limit")
public class RateLimitProperties {

    private boolean enabled = true;

    @Min(1)
    private int authMaxRequests = 20;

    @Min(1)
    private long authWindowSeconds = 60;

    @Min(1)
    private int webhookPreVerifyMaxRequests = 300;

    @Min(1)
    private int webhookMaxRequests = 120;

    @Min(1)
    private long webhookWindowSeconds = 60;

    @Min(1000)
    private long cleanupIntervalMs = 300000;

    @Min(1)
    private long retentionMinutes = 60;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getAuthMaxRequests() {
        return authMaxRequests;
    }

    public void setAuthMaxRequests(int authMaxRequests) {
        this.authMaxRequests = authMaxRequests;
    }

    public long getAuthWindowSeconds() {
        return authWindowSeconds;
    }

    public void setAuthWindowSeconds(long authWindowSeconds) {
        this.authWindowSeconds = authWindowSeconds;
    }

    public int getWebhookPreVerifyMaxRequests() {
        return webhookPreVerifyMaxRequests;
    }

    public void setWebhookPreVerifyMaxRequests(int webhookPreVerifyMaxRequests) {
        this.webhookPreVerifyMaxRequests = webhookPreVerifyMaxRequests;
    }

    public int getWebhookMaxRequests() {
        return webhookMaxRequests;
    }

    public void setWebhookMaxRequests(int webhookMaxRequests) {
        this.webhookMaxRequests = webhookMaxRequests;
    }

    public long getWebhookWindowSeconds() {
        return webhookWindowSeconds;
    }

    public void setWebhookWindowSeconds(long webhookWindowSeconds) {
        this.webhookWindowSeconds = webhookWindowSeconds;
    }

    public long getCleanupIntervalMs() {
        return cleanupIntervalMs;
    }

    public void setCleanupIntervalMs(long cleanupIntervalMs) {
        this.cleanupIntervalMs = cleanupIntervalMs;
    }

    public long getRetentionMinutes() {
        return retentionMinutes;
    }

    public void setRetentionMinutes(long retentionMinutes) {
        this.retentionMinutes = retentionMinutes;
    }
}
