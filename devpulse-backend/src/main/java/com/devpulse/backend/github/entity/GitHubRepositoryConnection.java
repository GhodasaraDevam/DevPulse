package com.devpulse.backend.github.entity;

import com.devpulse.backend.project.entity.Project;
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
import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity linking a DevPulse project to a GitHub repository.
 */
@Entity
@Table(name = "github_repositories")
public class GitHubRepositoryConnection {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", nullable = false, unique = true)
    private Project project;

    @Column(name = "github_repository_id", nullable = false, unique = true)
    private long githubRepositoryId;

    @Column(name = "owner_login", nullable = false, length = 255)
    private String ownerLogin;

    @Column(name = "repository_name", nullable = false, length = 255)
    private String repositoryName;

    @Column(name = "full_name", nullable = false, length = 512)
    private String fullName;

    @Column(name = "html_url", nullable = false, length = 1000)
    private String htmlUrl;

    @Column(name = "default_branch", length = 255)
    private String defaultBranch;

    @Column(name = "installation_id")
    private Long installationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "connection_mode", nullable = false, length = 20)
    private GitHubConnectionMode connectionMode = GitHubConnectionMode.MANUAL;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "app_installation_id")
    private GitHubInstallation appInstallation;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected GitHubRepositoryConnection() {
    }

    public GitHubRepositoryConnection(
            Project project,
            long githubRepositoryId,
            String ownerLogin,
            String repositoryName,
            String fullName,
            String htmlUrl,
            String defaultBranch,
            Long installationId
    ) {
        this.project = project;
        this.githubRepositoryId = githubRepositoryId;
        this.ownerLogin = ownerLogin;
        this.repositoryName = repositoryName;
        this.fullName = fullName;
        this.htmlUrl = htmlUrl;
        this.defaultBranch = defaultBranch;
        this.installationId = installationId;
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

    public Project getProject() {
        return project;
    }

    public long getGithubRepositoryId() {
        return githubRepositoryId;
    }

    public String getOwnerLogin() {
        return ownerLogin;
    }

    public String getRepositoryName() {
        return repositoryName;
    }

    public String getFullName() {
        return fullName;
    }

    public String getHtmlUrl() {
        return htmlUrl;
    }

    public String getDefaultBranch() {
        return defaultBranch;
    }

    public Long getInstallationId() {
        return installationId;
    }

    public GitHubConnectionMode getConnectionMode() {
        return connectionMode;
    }

    public void setConnectionMode(GitHubConnectionMode connectionMode) {
        this.connectionMode = connectionMode;
    }

    public GitHubInstallation getAppInstallation() {
        return appInstallation;
    }

    public void setAppInstallation(GitHubInstallation appInstallation) {
        this.appInstallation = appInstallation;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof GitHubRepositoryConnection other)) {
            return false;
        }
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }
}
