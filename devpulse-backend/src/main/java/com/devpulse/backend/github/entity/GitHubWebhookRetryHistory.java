package com.devpulse.backend.github.entity;

import com.devpulse.backend.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Immutable audit record for a manual retry request on a failed GitHub webhook delivery.
 */
@Entity
@Table(name = "github_webhook_retry_history")
public class GitHubWebhookRetryHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "delivery_id", nullable = false, updatable = false)
    private GitHubWebhookDelivery delivery;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requested_by_user_id", nullable = false, updatable = false)
    private User requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status", nullable = false, updatable = false, length = 20)
    private WebhookDeliveryStatus previousStatus;

    @Column(name = "previous_attempts", nullable = false, updatable = false)
    private int previousAttempts;

    @Column(name = "previous_last_error", updatable = false, length = 2000)
    private String previousLastError;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 20)
    private GitHubWebhookRetryOutcome outcome = GitHubWebhookRetryOutcome.QUEUED;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "outcome_error", length = 2000)
    private String outcomeError;

    protected GitHubWebhookRetryHistory() {
    }

    public GitHubWebhookRetryHistory(
            GitHubWebhookDelivery delivery,
            User requestedBy,
            WebhookDeliveryStatus previousStatus,
            int previousAttempts,
            String previousLastError
    ) {
        this.delivery = delivery;
        this.requestedBy = requestedBy;
        this.previousStatus = previousStatus;
        this.previousAttempts = previousAttempts;
        this.previousLastError = previousLastError;
        this.outcome = GitHubWebhookRetryOutcome.QUEUED;
    }

    @PrePersist
    protected void onCreate() {
        if (this.requestedAt == null) {
            this.requestedAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public GitHubWebhookDelivery getDelivery() {
        return delivery;
    }

    public User getRequestedBy() {
        return requestedBy;
    }

    public Instant getRequestedAt() {
        return requestedAt;
    }

    public WebhookDeliveryStatus getPreviousStatus() {
        return previousStatus;
    }

    public int getPreviousAttempts() {
        return previousAttempts;
    }

    public String getPreviousLastError() {
        return previousLastError;
    }

    public GitHubWebhookRetryOutcome getOutcome() {
        return outcome;
    }

    public void setOutcome(GitHubWebhookRetryOutcome outcome) {
        this.outcome = outcome;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }

    public String getOutcomeError() {
        return outcomeError;
    }

    public void setOutcomeError(String outcomeError) {
        this.outcomeError = outcomeError;
    }
}
