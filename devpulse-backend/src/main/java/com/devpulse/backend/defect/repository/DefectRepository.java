package com.devpulse.backend.defect.repository;

import com.devpulse.backend.defect.entity.Defect;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link Defect} with dynamic Specification filtering
 * and deadlock-safe pessimistic locking helpers for duplicate linking.
 */
public interface DefectRepository extends JpaRepository<Defect, UUID>, JpaSpecificationExecutor<Defect> {

    Optional<Defect> findByIdAndWorkspaceId(UUID id, UUID workspaceId);

    Optional<Defect> findByIdAndProjectIdAndWorkspaceId(UUID id, UUID projectId, UUID workspaceId);

    Optional<Defect> findByProjectIdAndDefectKeyIgnoreCase(UUID projectId, String defectKey);

    boolean existsByProjectId(UUID projectId);

    boolean existsByWorkspaceId(UUID workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Defect d WHERE d.id IN :ids AND d.workspace.id = :workspaceId ORDER BY d.id ASC")
    List<Defect> findAllByIdInAndWorkspaceIdOrderByIdAscForUpdate(
            @Param("ids") Collection<UUID> ids,
            @Param("workspaceId") UUID workspaceId
    );
}
