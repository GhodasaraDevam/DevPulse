package com.devpulse.backend.defect.repository;

import com.devpulse.backend.defect.entity.DefectAttachment;
import com.devpulse.backend.defect.entity.EvidenceCategory;
import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link DefectAttachment}.
 */
public interface DefectAttachmentRepository extends JpaRepository<DefectAttachment, UUID> {

    Page<DefectAttachment> findByDefectIdAndStatus(UUID defectId, AttachmentStatus status, Pageable pageable);

    Page<DefectAttachment> findByDefectIdAndStatusAndEvidenceCategory(
            UUID defectId,
            AttachmentStatus status,
            EvidenceCategory evidenceCategory,
            Pageable pageable
    );

    Optional<DefectAttachment> findByIdAndDefectIdAndStatus(UUID id, UUID defectId, AttachmentStatus status);
}
