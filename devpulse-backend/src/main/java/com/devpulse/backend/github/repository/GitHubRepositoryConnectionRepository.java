package com.devpulse.backend.github.repository;

import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link GitHubRepositoryConnection}.
 */
public interface GitHubRepositoryConnectionRepository extends JpaRepository<GitHubRepositoryConnection, UUID> {

    Optional<GitHubRepositoryConnection> findByProjectId(UUID projectId);

    @EntityGraph(attributePaths = {"project", "project.workspace"})
    Optional<GitHubRepositoryConnection> findByGithubRepositoryIdAndActiveTrue(long githubRepositoryId);

    boolean existsByProjectId(UUID projectId);

    boolean existsByGithubRepositoryId(long githubRepositoryId);
}
