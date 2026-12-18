package com.devpulse.backend.github.repository;

import com.devpulse.backend.github.entity.GitHubAppInstallState;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for single-use {@link GitHubAppInstallState} CSRF tokens.
 */
public interface GitHubAppInstallStateRepository extends JpaRepository<GitHubAppInstallState, UUID> {

    Optional<GitHubAppInstallState> findByStateHash(String stateHash);

    @Modifying(flushAutomatically = true)
    @Query("""
            UPDATE GitHubAppInstallState s
            SET s.usedAt = :now
            WHERE s.stateHash = :stateHash
              AND s.workspace.id = :workspaceId
              AND s.project.id = :projectId
              AND s.user.id = :userId
              AND s.usedAt IS NULL
              AND s.expiresAt > :now
            """)
    int consumeValidState(
            @Param("stateHash") String stateHash,
            @Param("workspaceId") UUID workspaceId,
            @Param("projectId") UUID projectId,
            @Param("userId") UUID userId,
            @Param("now") Instant now
    );
}
