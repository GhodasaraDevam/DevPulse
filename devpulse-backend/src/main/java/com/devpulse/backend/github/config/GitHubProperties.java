package com.devpulse.backend.github.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Externalized configuration properties for GitHub webhook verification and durable worker processing.
 */
@Validated
@ConfigurationProperties(prefix = "app.github")
public class GitHubProperties {

    private String webhookSecret;

    @Min(1024)
    private int maxWebhookPayloadBytes = 1048576;

    private boolean workerEnabled = true;

    @Min(1)
    private int workerBatchSize = 20;

    @Min(100)
    private long workerPollIntervalMs = 2000;

    @Min(100)
    private long workerRecoveryIntervalMs = 30000;

    @Min(1)
    private int workerMaxAttempts = 5;

    @Min(1)
    private long workerInitialBackoffSeconds = 5;

    @Min(1)
    private long workerMaxBackoffSeconds = 300;

    @Min(1)
    private long workerLockTimeoutSeconds = 60;

    @Min(1)
    private int workerProcessingTimeoutSeconds = 30;

    @NotBlank
    private String workerInstanceId = "devpulse-gh-worker-" + UUID.randomUUID().toString().substring(0, 8);

    public String getWebhookSecret() {
        return webhookSecret;
    }

    public void setWebhookSecret(String webhookSecret) {
        this.webhookSecret = webhookSecret;
    }

    public int getMaxWebhookPayloadBytes() {
        return maxWebhookPayloadBytes;
    }

    public void setMaxWebhookPayloadBytes(int maxWebhookPayloadBytes) {
        this.maxWebhookPayloadBytes = maxWebhookPayloadBytes;
    }

    public boolean isWorkerEnabled() {
        return workerEnabled;
    }

    public void setWorkerEnabled(boolean workerEnabled) {
        this.workerEnabled = workerEnabled;
    }

    public int getWorkerBatchSize() {
        return workerBatchSize;
    }

    public void setWorkerBatchSize(int workerBatchSize) {
        this.workerBatchSize = workerBatchSize;
    }

    public long getWorkerPollIntervalMs() {
        return workerPollIntervalMs;
    }

    public void setWorkerPollIntervalMs(long workerPollIntervalMs) {
        this.workerPollIntervalMs = workerPollIntervalMs;
    }

    public long getWorkerRecoveryIntervalMs() {
        return workerRecoveryIntervalMs;
    }

    public void setWorkerRecoveryIntervalMs(long workerRecoveryIntervalMs) {
        this.workerRecoveryIntervalMs = workerRecoveryIntervalMs;
    }

    public int getWorkerMaxAttempts() {
        return workerMaxAttempts;
    }

    public void setWorkerMaxAttempts(int workerMaxAttempts) {
        this.workerMaxAttempts = workerMaxAttempts;
    }

    public long getWorkerInitialBackoffSeconds() {
        return workerInitialBackoffSeconds;
    }

    public void setWorkerInitialBackoffSeconds(long workerInitialBackoffSeconds) {
        this.workerInitialBackoffSeconds = workerInitialBackoffSeconds;
    }

    public long getWorkerMaxBackoffSeconds() {
        return workerMaxBackoffSeconds;
    }

    public void setWorkerMaxBackoffSeconds(long workerMaxBackoffSeconds) {
        this.workerMaxBackoffSeconds = workerMaxBackoffSeconds;
    }

    public long getWorkerLockTimeoutSeconds() {
        return workerLockTimeoutSeconds;
    }

    public void setWorkerLockTimeoutSeconds(long workerLockTimeoutSeconds) {
        this.workerLockTimeoutSeconds = workerLockTimeoutSeconds;
    }

    public int getWorkerProcessingTimeoutSeconds() {
        return workerProcessingTimeoutSeconds;
    }

    public void setWorkerProcessingTimeoutSeconds(int workerProcessingTimeoutSeconds) {
        this.workerProcessingTimeoutSeconds = workerProcessingTimeoutSeconds;
    }

    public String getWorkerInstanceId() {
        return workerInstanceId;
    }

    public void setWorkerInstanceId(String workerInstanceId) {
        this.workerInstanceId = workerInstanceId;
    }
}
