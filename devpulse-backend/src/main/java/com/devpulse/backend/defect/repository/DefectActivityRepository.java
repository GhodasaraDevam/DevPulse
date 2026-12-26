package com.devpulse.backend.defect.repository;

import com.devpulse.backend.defect.entity.DefectActivity;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/**
 * Append-only Spring Data JPA repository for {@link DefectActivity}.
 */
public interface DefectActivityRepository
        extends JpaRepository<DefectActivity, UUID>, JpaSpecificationExecutor<DefectActivity> {

    Page<DefectActivity> findByDefectId(UUID defectId, Pageable pageable);
}
