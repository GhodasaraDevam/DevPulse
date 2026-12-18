package com.devpulse.backend.outbox.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Externalized configuration properties for the transactional outbox publisher and RabbitMQ topology.
 */
@Validated
@ConfigurationProperties(prefix = "app.outbox")
public class OutboxProperties {

    private boolean enabled = true;

    private boolean adaptiveIdleBackoffEnabled = false;

    @Min(1000)
    private long maxIdlePollIntervalMs = 360000;

    @Min(1)
    private int batchSize = 50;

    @Min(100)
    private long pollIntervalMs = 2000;

    @Min(100)
    private long recoveryIntervalMs = 30000;

    @Min(1)
    private int maxAttempts = 5;

    @Min(1)
    private long initialBackoffSeconds = 5;

    @Min(1)
    private long maxBackoffSeconds = 300;

    @Min(1)
    private long lockTimeoutSeconds = 60;

    @Min(1)
    private long confirmTimeoutSeconds = 5;

    @NotBlank
    private String instanceId = "devpulse-outbox-" + UUID.randomUUID().toString().substring(0, 8);

    @NotBlank
    private String exchange = "devpulse.domain.events";

    @NotBlank
    private String queue = "devpulse.domain.events.queue";

    @NotBlank
    private String routingKeyPattern = "devpulse.#";

    @NotBlank
    private String deadLetterExchange = "devpulse.domain.events.dlx";

    @NotBlank
    private String deadLetterQueue = "devpulse.domain.events.dlq";

    @NotBlank
    private String deadLetterRoutingKey = "devpulse.dead-letter";

    private boolean retentionEnabled = true;

    @Min(1000)
    private long retentionIntervalMs = 3600000;

    @Min(1)
    private long retentionHours = 168;

    @Min(24)
    private long minimumRetentionHours = 24;

    @Min(1)
    private int retentionBatchSize = 500;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public long getPollIntervalMs() {
        return pollIntervalMs;
    }

    public void setPollIntervalMs(long pollIntervalMs) {
        this.pollIntervalMs = pollIntervalMs;
    }

    public long getRecoveryIntervalMs() {
        return recoveryIntervalMs;
    }

    public void setRecoveryIntervalMs(long recoveryIntervalMs) {
        this.recoveryIntervalMs = recoveryIntervalMs;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public long getInitialBackoffSeconds() {
        return initialBackoffSeconds;
    }

    public void setInitialBackoffSeconds(long initialBackoffSeconds) {
        this.initialBackoffSeconds = initialBackoffSeconds;
    }

    public long getMaxBackoffSeconds() {
        return maxBackoffSeconds;
    }

    public void setMaxBackoffSeconds(long maxBackoffSeconds) {
        this.maxBackoffSeconds = maxBackoffSeconds;
    }

    public long getLockTimeoutSeconds() {
        return lockTimeoutSeconds;
    }

    public void setLockTimeoutSeconds(long lockTimeoutSeconds) {
        this.lockTimeoutSeconds = lockTimeoutSeconds;
    }

    public long getConfirmTimeoutSeconds() {
        return confirmTimeoutSeconds;
    }

    public void setConfirmTimeoutSeconds(long confirmTimeoutSeconds) {
        this.confirmTimeoutSeconds = confirmTimeoutSeconds;
    }

    public String getInstanceId() {
        return instanceId;
    }

    public void setInstanceId(String instanceId) {
        this.instanceId = instanceId;
    }

    public String getExchange() {
        return exchange;
    }

    public void setExchange(String exchange) {
        this.exchange = exchange;
    }

    public String getQueue() {
        return queue;
    }

    public void setQueue(String queue) {
        this.queue = queue;
    }

    public String getRoutingKeyPattern() {
        return routingKeyPattern;
    }

    public void setRoutingKeyPattern(String routingKeyPattern) {
        this.routingKeyPattern = routingKeyPattern;
    }

    public String getDeadLetterExchange() {
        return deadLetterExchange;
    }

    public void setDeadLetterExchange(String deadLetterExchange) {
        this.deadLetterExchange = deadLetterExchange;
    }

    public String getDeadLetterQueue() {
        return deadLetterQueue;
    }

    public void setDeadLetterQueue(String deadLetterQueue) {
        this.deadLetterQueue = deadLetterQueue;
    }

    public String getDeadLetterRoutingKey() {
        return deadLetterRoutingKey;
    }

    public void setDeadLetterRoutingKey(String deadLetterRoutingKey) {
        this.deadLetterRoutingKey = deadLetterRoutingKey;
    }

    public boolean isRetentionEnabled() {
        return retentionEnabled;
    }

    public void setRetentionEnabled(boolean retentionEnabled) {
        this.retentionEnabled = retentionEnabled;
    }

    public long getRetentionIntervalMs() {
        return retentionIntervalMs;
    }

    public void setRetentionIntervalMs(long retentionIntervalMs) {
        this.retentionIntervalMs = retentionIntervalMs;
    }

    public long getRetentionHours() {
        return retentionHours;
    }

    public void setRetentionHours(long retentionHours) {
        this.retentionHours = retentionHours;
    }

    public long getMinimumRetentionHours() {
        return minimumRetentionHours;
    }

    public void setMinimumRetentionHours(long minimumRetentionHours) {
        this.minimumRetentionHours = minimumRetentionHours;
    }

    public int getRetentionBatchSize() {
        return retentionBatchSize;
    }

    public void setRetentionBatchSize(int retentionBatchSize) {
        this.retentionBatchSize = retentionBatchSize;
    }

    public long getEffectiveRetentionHours() {
        return Math.max(retentionHours, minimumRetentionHours);
    }

    public boolean isAdaptiveIdleBackoffEnabled() {
        return adaptiveIdleBackoffEnabled;
    }

    public void setAdaptiveIdleBackoffEnabled(boolean adaptiveIdleBackoffEnabled) {
        this.adaptiveIdleBackoffEnabled = adaptiveIdleBackoffEnabled;
    }

    public long getMaxIdlePollIntervalMs() {
        return maxIdlePollIntervalMs;
    }

    public void setMaxIdlePollIntervalMs(long maxIdlePollIntervalMs) {
        this.maxIdlePollIntervalMs = maxIdlePollIntervalMs;
    }
}
