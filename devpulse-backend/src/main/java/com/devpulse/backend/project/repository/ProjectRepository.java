package com.devpulse.backend.project.repository;

import com.devpulse.backend.project.entity.Project;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link Project}.
 */
public interface ProjectRepository extends JpaRepository<Project, UUID> {

    List<Project> findByWorkspaceId(UUID workspaceId);

    Page<Project> findByWorkspaceId(UUID workspaceId, Pageable pageable);

    Optional<Project> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Project p WHERE p.id = :id AND p.workspace.id = :workspaceId")
    Optional<Project> findByIdAndWorkspaceIdForUpdate(
            @Param("id") UUID id,
            @Param("workspaceId") UUID workspaceId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Project p WHERE p.workspace.id = :workspaceId ORDER BY p.id ASC")
    List<Project> findAllByWorkspaceIdOrderByIdAscForUpdate(@Param("workspaceId") UUID workspaceId);

    boolean existsByWorkspaceIdAndProjectKey(UUID workspaceId, String projectKey);
}
