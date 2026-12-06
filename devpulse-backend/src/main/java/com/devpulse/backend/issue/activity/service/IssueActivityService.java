package com.devpulse.backend.issue.activity.service;

import com.devpulse.backend.issue.activity.dto.IssueActivityPageResponse;
import com.devpulse.backend.issue.activity.dto.IssueActivityResponse;
import com.devpulse.backend.issue.activity.entity.IssueActivity;
import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.repository.IssueActivityRepository;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueNotFoundException;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import jakarta.persistence.criteria.Predicate;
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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Append-only service for recording and querying issue activity history within business transactions.
 */
@Service
public class IssueActivityService {

    private static final int MAX_PAGE_SIZE = 100;

    private final IssueActivityRepository activityRepository;
    private final IssueRepository issueRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceAuthorizationService authorizationService;

    public IssueActivityService(
            IssueActivityRepository activityRepository,
            IssueRepository issueRepository,
            ProjectRepository projectRepository,
            WorkspaceAuthorizationService authorizationService
    ) {
        this.activityRepository = activityRepository;
        this.issueRepository = issueRepository;
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordActivity(
            Issue issue,
            User actor,
            IssueActivityType activityType,
            String description,
            Map<String, Object> metadata
    ) {
        String snapshot = actor != null ? actor.getFullName() : "System";
        recordActivity(issue, actor, snapshot, activityType, description, metadata);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordActivity(
            Issue issue,
            User actor,
            String actorNameSnapshot,
            IssueActivityType activityType,
            String description,
            Map<String, Object> metadata
    ) {
        String snapshot = (actorNameSnapshot != null && !actorNameSnapshot.isBlank())
                ? actorNameSnapshot
                : (actor != null ? actor.getFullName() : "System");
        IssueActivity activity = new IssueActivity(
                issue,
                actor,
                snapshot,
                activityType,
                description,
                metadata
        );
        activityRepository.save(activity);
    }

    @Transactional(readOnly = true)
    public IssueActivityPageResponse listActivities(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID actorUserId,
            IssueActivityType activityType,
            UUID filterActorId,
            int page,
            int size
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
        if (issueRepository.findByIdAndProjectId(issueId, projectId).isEmpty()) {
            throw new IssueNotFoundException("Issue not found");
        }

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(
                safePage,
                safeSize,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
        );

        Specification<IssueActivity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("issue").get("id"), issueId));
            if (activityType != null) {
                predicates.add(cb.equal(root.get("activityType"), activityType));
            }
            if (filterActorId != null) {
                predicates.add(cb.equal(root.get("actor").get("id"), filterActorId));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };

        Page<IssueActivity> activityPage = activityRepository.findAll(spec, pageable);
        List<IssueActivityResponse> content = activityPage.getContent().stream()
                .map(this::toResponse)
                .toList();

        return new IssueActivityPageResponse(
                content,
                activityPage.getNumber(),
                activityPage.getSize(),
                activityPage.getTotalElements(),
                activityPage.getTotalPages(),
                activityPage.isFirst(),
                activityPage.isLast()
        );
    }

    private IssueActivityResponse toResponse(IssueActivity activity) {
        User actor = activity.getActor();
        UUID actorId = actor != null ? actor.getId() : null;
        String actorName = actor != null
                ? actor.getFullName()
                : resolveDeletedOrSystemName(activity.getActorNameSnapshot());

        return new IssueActivityResponse(
                activity.getId(),
                activity.getIssue().getId(),
                actorId,
                actorName,
                activity.getActivityType(),
                activity.getDescription(),
                activity.getMetadata() != null ? activity.getMetadata() : Map.of(),
                activity.getCreatedAt()
        );
    }

    private String resolveDeletedOrSystemName(String snapshot) {
        if (snapshot == null || snapshot.isBlank() || "System".equals(snapshot)) {
            return "System";
        }
        return snapshot;
    }
}
