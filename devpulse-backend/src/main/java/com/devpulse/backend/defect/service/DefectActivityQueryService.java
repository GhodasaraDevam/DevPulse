package com.devpulse.backend.defect.service;

import com.devpulse.backend.defect.dto.DefectActivityPageResponse;
import com.devpulse.backend.defect.dto.DefectActivityResponse;
import com.devpulse.backend.defect.entity.DefectActivity;
import com.devpulse.backend.defect.entity.DefectActivityType;
import com.devpulse.backend.defect.repository.DefectActivityRepository;
import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only query service for immutable defect audit trail history.
 */
@Service
public class DefectActivityQueryService {

    private static final int MAX_PAGE_SIZE = 100;

    private final DefectActivityRepository activityRepository;
    private final DefectRepository defectRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceAuthorizationService authorizationService;

    public DefectActivityQueryService(
            DefectActivityRepository activityRepository,
            DefectRepository defectRepository,
            ProjectRepository projectRepository,
            WorkspaceAuthorizationService authorizationService
    ) {
        this.activityRepository = activityRepository;
        this.defectRepository = defectRepository;
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public DefectActivityPageResponse listActivities(
            UUID workspaceId,
            UUID projectId,
            UUID defectId,
            UUID actorUserId,
            DefectActivityType activityType,
            String fieldName,
            UUID filterActorId,
            Instant from,
            Instant to,
            int page,
            int size
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
        if (defectRepository.findByIdAndProjectIdAndWorkspaceId(defectId, projectId, workspaceId).isEmpty()) {
            throw new DefectNotFoundException("Defect not found");
        }

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(
                safePage, safeSize, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
        );

        Specification<DefectActivity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("defect").get("id"), defectId));
            if (activityType != null) {
                predicates.add(cb.equal(root.get("activityType"), activityType));
            }
            if (fieldName != null && !fieldName.isBlank()) {
                predicates.add(cb.equal(root.get("fieldName"), fieldName.trim()));
            }
            if (filterActorId != null) {
                predicates.add(cb.equal(root.get("actor").get("id"), filterActorId));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<DefectActivity> resultPage = activityRepository.findAll(spec, pageable);
        List<DefectActivityResponse> content = resultPage.getContent().stream()
                .map(this::toResponse)
                .toList();

        return new DefectActivityPageResponse(
                content,
                resultPage.getNumber(),
                resultPage.getSize(),
                resultPage.getTotalElements(),
                resultPage.getTotalPages(),
                resultPage.isFirst(),
                resultPage.isLast()
        );
    }

    private DefectActivityResponse toResponse(DefectActivity a) {
        return new DefectActivityResponse(
                a.getId(),
                a.getDefect().getId(),
                a.getActor() != null ? a.getActor().getId() : null,
                a.getActorNameSnapshot(),
                a.getActorRoleSnapshot(),
                a.getActivityType(),
                a.getFieldName(),
                a.getPreviousValue() != null ? a.getPreviousValue() : Map.of(),
                a.getNewValue() != null ? a.getNewValue() : Map.of(),
                a.getReason(),
                a.getDescription(),
                a.getMetadata() != null ? a.getMetadata() : Map.of(),
                a.getRequestId(),
                a.getCreatedAt()
        );
    }
}
