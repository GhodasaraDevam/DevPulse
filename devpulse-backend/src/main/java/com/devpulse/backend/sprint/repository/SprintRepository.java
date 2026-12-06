package com.devpulse.backend.sprint.repository;

import com.devpulse.backend.sprint.entity.Sprint;
import com.devpulse.backend.sprint.entity.SprintStatus;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link Sprint}.
 */
public interface SprintRepository extends JpaRepository<Sprint, UUID> {

    Page<Sprint> findByProjectId(UUID projectId, Pageable pageable);

    Page<Sprint> findByProjectIdAndStatus(UUID projectId, SprintStatus status, Pageable pageable);

    Optional<Sprint> findByIdAndProjectId(UUID id, UUID projectId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Sprint s WHERE s.id = :id AND s.project.id = :projectId")
    Optional<Sprint> findByIdAndProjectIdForUpdate(
            @Param("id") UUID id,
            @Param("projectId") UUID projectId
    );

    boolean existsByProjectIdAndStatus(UUID projectId, SprintStatus status);
}
