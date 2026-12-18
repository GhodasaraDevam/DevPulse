package com.devpulse.backend.github.repository;

import com.devpulse.backend.github.entity.GitHubConnectionMode;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link GitHubRepositoryConnection}.
 */
public interface GitHubRepositoryConnectionRepository extends JpaRepository<GitHubRepositoryConnection, UUID> {

    Optional<GitHubRepositoryConnection> findByProjectId(UUID projectId);

    @EntityGraph(attributePaths = {"project", "project.workspace", "appInstallation"})
    Optional<GitHubRepositoryConnection> findByGithubRepositoryIdAndActiveTrue(long githubRepositoryId);

    @EntityGraph(attributePaths = {"project", "project.workspace"})
    List<GitHubRepositoryConnection> findByAppInstallationIdAndConnectionMode(
            UUID appInstallationId,
            GitHubConnectionMode connectionMode
    );

    @EntityGraph(attributePaths = {"project", "project.workspace"})
    List<GitHubRepositoryConnection> findByAppInstallationIdAndConnectionModeAndGithubRepositoryIdIn(
            UUID appInstallationId,
            GitHubConnectionMode connectionMode,
            Collection<Long> githubRepositoryIds
    );

    boolean existsByProjectId(UUID projectId);

    boolean existsByGithubRepositoryId(long githubRepositoryId);
}
