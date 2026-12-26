package com.devpulse.backend.defect.repository;

import com.devpulse.backend.defect.entity.DefectComment;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link DefectComment}.
 */
public interface DefectCommentRepository extends JpaRepository<DefectComment, UUID> {

    Page<DefectComment> findByDefectId(UUID defectId, Pageable pageable);

    Optional<DefectComment> findByIdAndDefectId(UUID id, UUID defectId);
}
