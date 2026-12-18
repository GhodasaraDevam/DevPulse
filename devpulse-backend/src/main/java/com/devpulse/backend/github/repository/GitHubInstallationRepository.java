package com.devpulse.backend.github.repository;

import com.devpulse.backend.github.entity.GitHubInstallation;
import com.devpulse.backend.github.entity.GitHubInstallationStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for workspace-scoped {@link GitHubInstallation} records.
 */
public interface GitHubInstallationRepository extends JpaRepository<GitHubInstallation, UUID> {

    Optional<GitHubInstallation> findByGithubInstallationId(long githubInstallationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM GitHubInstallation i WHERE i.githubInstallationId = :githubInstallationId")
    Optional<GitHubInstallation> findByGithubInstallationIdForUpdate(@Param("githubInstallationId") long githubInstallationId);

    Optional<GitHubInstallation> findByWorkspaceIdAndStatusNot(UUID workspaceId, GitHubInstallationStatus status);

    Optional<GitHubInstallation> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    List<GitHubInstallation> findByWorkspaceIdOrderByCreatedAtDesc(UUID workspaceId);
}
