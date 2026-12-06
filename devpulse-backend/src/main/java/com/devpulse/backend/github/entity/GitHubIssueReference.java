package com.devpulse.backend.github.entity;

import com.devpulse.backend.issue.entity.Issue;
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
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;

/**
 * Links a GitHub commit or pull request to a DevPulse issue.
 */
@Entity
@Table(
        name = "github_issue_references",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_github_issue_refs_unique",
                columnNames = {"issue_id", "reference_type", "external_id"}
        )
)
public class GitHubIssueReference {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "issue_id", nullable = false, updatable = false)
    private Issue issue;

    @Column(name = "github_repository_id", nullable = false, updatable = false)
    private long githubRepositoryId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reference_type", nullable = false, updatable = false, length = 20)
    private GitHubReferenceType referenceType;

    @Column(name = "external_id", nullable = false, updatable = false, length = 100)
    private String externalId;

    @Column(name = "title", length = 500)
    private String title;

    @Column(name = "url", nullable = false, length = 1000)
    private String url;

    @Column(name = "author_login", length = 255)
    private String authorLogin;

    @Column(name = "state", length = 50)
    private String state;

    @Column(name = "head_sha", length = 64)
    private String headSha;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected GitHubIssueReference() {
    }

    public GitHubIssueReference(
            Issue issue,
            long githubRepositoryId,
            GitHubReferenceType referenceType,
            String externalId,
            String title,
            String url,
            String authorLogin,
            String state
    ) {
        this.issue = issue;
        this.githubRepositoryId = githubRepositoryId;
        this.referenceType = referenceType;
        this.externalId = externalId;
        this.title = title;
        this.url = url;
        this.authorLogin = authorLogin;
        this.state = state;
    }

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        if (this.updatedAt == null) {
            this.updatedAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Issue getIssue() {
        return issue;
    }

    public long getGithubRepositoryId() {
        return githubRepositoryId;
    }

    public GitHubReferenceType getReferenceType() {
        return referenceType;
    }

    public String getExternalId() {
        return externalId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getUrl() {
        return url;
    }

    public String getAuthorLogin() {
        return authorLogin;
    }

    public String getState() {
        return state;
    }

    public void setState(String state) {
        this.state = state;
    }

    public String getHeadSha() {
        return headSha;
    }

    public void setHeadSha(String headSha) {
        this.headSha = headSha;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
