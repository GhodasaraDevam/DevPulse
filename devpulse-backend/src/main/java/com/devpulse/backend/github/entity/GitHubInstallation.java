package com.devpulse.backend.github.entity;

import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.Workspace;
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
 * Workspace-scoped record of an authorized GitHub App installation.
 */
@Entity
@Table(name = "github_installations")
public class GitHubInstallation {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "workspace_id", nullable = false, updatable = false)
    private Workspace workspace;

    @Column(name = "github_installation_id", nullable = false, unique = true)
    private long githubInstallationId;

    @Column(name = "account_login", nullable = false, length = 255)
    private String accountLogin;

    @Column(name = "account_type", nullable = false, length = 20)
    private String accountType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private GitHubInstallationStatus status = GitHubInstallationStatus.ACTIVE;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "installed_by_user_id")
    private User installedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected GitHubInstallation() {
    }

    public GitHubInstallation(
            Workspace workspace,
            long githubInstallationId,
            String accountLogin,
            String accountType,
            GitHubInstallationStatus status,
            User installedBy
    ) {
        this.workspace = workspace;
        this.githubInstallationId = githubInstallationId;
        this.accountLogin = accountLogin;
        this.accountType = accountType;
        this.status = status != null ? status : GitHubInstallationStatus.ACTIVE;
        this.installedBy = installedBy;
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

    public Workspace getWorkspace() {
        return workspace;
    }

    public long getGithubInstallationId() {
        return githubInstallationId;
    }

    public String getAccountLogin() {
        return accountLogin;
    }

    public void setAccountLogin(String accountLogin) {
        this.accountLogin = accountLogin;
    }

    public String getAccountType() {
        return accountType;
    }

    public void setAccountType(String accountType) {
        this.accountType = accountType;
    }

    public GitHubInstallationStatus getStatus() {
        return status;
    }

    public void setStatus(GitHubInstallationStatus status) {
        this.status = status;
    }

    public User getInstalledBy() {
        return installedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
