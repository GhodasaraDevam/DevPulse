package com.devpulse.backend.github.repository;

import com.devpulse.backend.github.entity.GitHubIssueReference;
import com.devpulse.backend.github.entity.GitHubReferenceType;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link GitHubIssueReference}.
 */
public interface GitHubIssueReferenceRepository extends JpaRepository<GitHubIssueReference, UUID> {

    List<GitHubIssueReference> findByIssueIdOrderByCreatedAtDesc(UUID issueId);

    Optional<GitHubIssueReference> findByIssueIdAndReferenceTypeAndExternalId(
            UUID issueId,
            GitHubReferenceType referenceType,
            String externalId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r FROM GitHubIssueReference r
            WHERE r.issue.id = :issueId
              AND r.referenceType = :referenceType
              AND r.externalId = :externalId
            """)
    Optional<GitHubIssueReference> findByIssueIdAndReferenceTypeAndExternalIdForUpdate(
            @Param("issueId") UUID issueId,
            @Param("referenceType") GitHubReferenceType referenceType,
            @Param("externalId") String externalId
    );

    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO github_issue_references (
                id, issue_id, github_repository_id, reference_type, external_id,
                title, url, author_login, state, head_sha, created_at, updated_at
            )
            VALUES (
                gen_random_uuid(), :issueId, :githubRepositoryId, :referenceType, :externalId,
                :title, :url, :authorLogin, :state, :headSha, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
            )
            ON CONFLICT (issue_id, reference_type, external_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("issueId") UUID issueId,
            @Param("githubRepositoryId") long githubRepositoryId,
            @Param("referenceType") String referenceType,
            @Param("externalId") String externalId,
            @Param("title") String title,
            @Param("url") String url,
            @Param("authorLogin") String authorLogin,
            @Param("state") String state,
            @Param("headSha") String headSha
    );
}
