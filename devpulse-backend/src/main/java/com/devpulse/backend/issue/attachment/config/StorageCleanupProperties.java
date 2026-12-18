package com.devpulse.backend.issue.attachment.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Externalized configuration properties for the durable object-storage cleanup worker.
 */
@Validated
@ConfigurationProperties(prefix = "app.storage.cleanup")
public class StorageCleanupProperties {

    private boolean enabled = true;

    @Min(1)
    private int batchSize = 50;

    @Min(100)
    private long pollIntervalMs = 5000;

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

    @NotBlank
    private String instanceId = "devpulse-storage-cleanup-" + UUID.randomUUID().toString().substring(0, 8);

    private boolean reconciliationEnabled = true;

    @Min(100)
    private long reconciliationIntervalMs = 60000;

    @Min(0)
    private long pendingDeletionGraceSeconds = 300;

    @Min(1)
    private int reconciliationBatchSize = 50;

    private boolean retentionEnabled = false;

    @Min(1000)
    private long retentionIntervalMs = 3600000;

    @Min(1)
    private int completedRetentionDays = 30;

    @Min(1)
    private int failedRetentionDays = 90;

    @Min(1)
    private int retentionBatchSize = 200;

    @Min(1)
    private long healthPendingAgeThresholdSeconds = 900;

    @Min(1)
    private long healthPendingDeletionAgeThresholdSeconds = 900;

    private boolean healthFailOnAlert = false;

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

    public String getInstanceId() {
        return instanceId;
    }

    public void setInstanceId(String instanceId) {
        this.instanceId = instanceId;
    }

    public boolean isReconciliationEnabled() {
        return reconciliationEnabled;
    }

    public void setReconciliationEnabled(boolean reconciliationEnabled) {
        this.reconciliationEnabled = reconciliationEnabled;
    }

    public long getReconciliationIntervalMs() {
        return reconciliationIntervalMs;
    }

    public void setReconciliationIntervalMs(long reconciliationIntervalMs) {
        this.reconciliationIntervalMs = reconciliationIntervalMs;
    }

    public long getPendingDeletionGraceSeconds() {
        return pendingDeletionGraceSeconds;
    }

    public void setPendingDeletionGraceSeconds(long pendingDeletionGraceSeconds) {
        this.pendingDeletionGraceSeconds = pendingDeletionGraceSeconds;
    }

    public int getReconciliationBatchSize() {
        return reconciliationBatchSize;
    }

    public void setReconciliationBatchSize(int reconciliationBatchSize) {
        this.reconciliationBatchSize = reconciliationBatchSize;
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

    public int getCompletedRetentionDays() {
        return completedRetentionDays;
    }

    public void setCompletedRetentionDays(int completedRetentionDays) {
        this.completedRetentionDays = completedRetentionDays;
    }

    public int getFailedRetentionDays() {
        return failedRetentionDays;
    }

    public void setFailedRetentionDays(int failedRetentionDays) {
        this.failedRetentionDays = failedRetentionDays;
    }

    public int getRetentionBatchSize() {
        return retentionBatchSize;
    }

    public void setRetentionBatchSize(int retentionBatchSize) {
        this.retentionBatchSize = retentionBatchSize;
    }

    public long getHealthPendingAgeThresholdSeconds() {
        return healthPendingAgeThresholdSeconds;
    }

    public void setHealthPendingAgeThresholdSeconds(long healthPendingAgeThresholdSeconds) {
        this.healthPendingAgeThresholdSeconds = healthPendingAgeThresholdSeconds;
    }

    public long getHealthPendingDeletionAgeThresholdSeconds() {
        return healthPendingDeletionAgeThresholdSeconds;
    }

    public void setHealthPendingDeletionAgeThresholdSeconds(long healthPendingDeletionAgeThresholdSeconds) {
        this.healthPendingDeletionAgeThresholdSeconds = healthPendingDeletionAgeThresholdSeconds;
    }

    public boolean isHealthFailOnAlert() {
        return healthFailOnAlert;
    }

    public void setHealthFailOnAlert(boolean healthFailOnAlert) {
        this.healthFailOnAlert = healthFailOnAlert;
    }
}
