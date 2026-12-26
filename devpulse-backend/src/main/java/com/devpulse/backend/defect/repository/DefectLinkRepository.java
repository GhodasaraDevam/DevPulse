package com.devpulse.backend.defect.repository;

import com.devpulse.backend.defect.entity.DefectLink;
import com.devpulse.backend.defect.entity.DefectLinkType;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link DefectLink}.
 */
public interface DefectLinkRepository extends JpaRepository<DefectLink, UUID> {

    List<DefectLink> findBySourceDefectId(UUID sourceDefectId);

    List<DefectLink> findByTargetDefectId(UUID targetDefectId);

    List<DefectLink> findBySourceDefectIdAndLinkType(UUID sourceDefectId, DefectLinkType linkType);

    void deleteBySourceDefectIdAndLinkType(UUID sourceDefectId, DefectLinkType linkType);
}
