package com.devpulse.backend.kanban.service;

import com.devpulse.backend.issue.dto.IssueLabelResponse;
import com.devpulse.backend.issue.dto.IssueResponse;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueLabelAssignmentRepository;
import com.devpulse.backend.issue.repository.IssueLabelRepository;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueLabelNotFoundException;
import com.devpulse.backend.issue.service.IssueLabelService;
import com.devpulse.backend.issue.service.IssueService;
import com.devpulse.backend.kanban.dto.KanbanBoardResponse;
import com.devpulse.backend.kanban.dto.KanbanColumnResponse;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.sprint.repository.SprintRepository;
import com.devpulse.backend.sprint.service.SprintNotFoundException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service assembling the read-only Kanban board view over project issues with per-column pagination.
 */
@Service
public class KanbanBoardService {

    private static final int MAX_PAGE_SIZE = 100;

    private static final List<IssueStatus> BOARD_COLUMN_ORDER = List.of(
            IssueStatus.BACKLOG,
            IssueStatus.TODO,
            IssueStatus.IN_PROGRESS,
            IssueStatus.IN_REVIEW,
            IssueStatus.DONE,
            IssueStatus.CANCELLED
    );

    private static final Map<IssueStatus, String> COLUMN_DISPLAY_NAMES = buildDisplayNames();

    private static final Sort DEFAULT_BOARD_SORT = Sort.by(
            Sort.Order.desc("updatedAt"),
            Sort.Order.desc("createdAt")
    );

    private final IssueRepository issueRepository;
    private final IssueLabelAssignmentRepository labelAssignmentRepository;
    private final IssueLabelRepository issueLabelRepository;
    private final ProjectRepository projectRepository;
    private final SprintRepository sprintRepository;
    private final WorkspaceAuthorizationService authorizationService;

    public KanbanBoardService(
            IssueRepository issueRepository,
            IssueLabelAssignmentRepository labelAssignmentRepository,
            IssueLabelRepository issueLabelRepository,
            ProjectRepository projectRepository,
            SprintRepository sprintRepository,
            WorkspaceAuthorizationService authorizationService
    ) {
        this.issueRepository = issueRepository;
        this.labelAssignmentRepository = labelAssignmentRepository;
        this.issueLabelRepository = issueLabelRepository;
        this.projectRepository = projectRepository;
        this.sprintRepository = sprintRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public KanbanBoardResponse getBoard(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId,
            UUID assigneeId,
            UUID reporterId,
            IssuePriority priority,
            IssueType issueType,
            UUID labelId,
            UUID sprintId,
            String search,
            int page,
            int size
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
        if (sprintId != null && sprintRepository.findByIdAndProjectId(sprintId, projectId).isEmpty()) {
            throw new SprintNotFoundException("Sprint not found");
        }
        if (labelId != null && issueLabelRepository.findByIdAndWorkspaceId(labelId, workspaceId).isEmpty()) {
            throw new IssueLabelNotFoundException("Label not found");
        }

        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        Pageable columnPageable = PageRequest.of(safePage, safeSize, DEFAULT_BOARD_SORT);

        Map<IssueStatus, Page<Issue>> pagesByStatus = new EnumMap<>(IssueStatus.class);
        List<UUID> allIssueIds = new ArrayList<>();
        long totalMatchingIssues = 0L;

        for (IssueStatus status : BOARD_COLUMN_ORDER) {
            Specification<Issue> spec = IssueService.buildFilterSpec(
                    projectId,
                    status,
                    priority,
                    issueType,
                    assigneeId,
                    reporterId,
                    labelId,
                    sprintId,
                    search
            );
            Page<Issue> columnPage = issueRepository.findAll(spec, columnPageable);
            pagesByStatus.put(status, columnPage);
            totalMatchingIssues += columnPage.getTotalElements();
            columnPage.getContent().forEach(issue -> allIssueIds.add(issue.getId()));
        }

        Map<UUID, List<IssueLabelResponse>> labelsByIssueId = allIssueIds.isEmpty()
                ? Map.of()
                : labelAssignmentRepository.findByIdIssueIdIn(allIssueIds).stream()
                        .collect(Collectors.groupingBy(
                                a -> a.getId().getIssueId(),
                                Collectors.mapping(
                                        a -> IssueLabelService.toResponse(a.getLabel(), workspaceId),
                                        Collectors.toList()
                                )
                        ));

        List<KanbanColumnResponse> columns = BOARD_COLUMN_ORDER.stream()
                .map(status -> {
                    Page<Issue> columnPage = pagesByStatus.get(status);
                    List<IssueResponse> cards = columnPage.getContent().stream()
                            .map(issue -> toIssueCard(
                                    issue,
                                    workspaceId,
                                    projectId,
                                    labelsByIssueId.getOrDefault(issue.getId(), List.of())
                            ))
                            .toList();
                    return new KanbanColumnResponse(
                            status,
                            COLUMN_DISPLAY_NAMES.get(status),
                            columnPage.getTotalElements(),
                            cards,
                            columnPage.getNumber(),
                            columnPage.getSize(),
                            columnPage.getTotalPages(),
                            columnPage.isFirst(),
                            columnPage.isLast()
                    );
                })
                .toList();

        return new KanbanBoardResponse(workspaceId, projectId, totalMatchingIssues, columns);
    }

    private IssueResponse toIssueCard(
            Issue issue,
            UUID workspaceId,
            UUID projectId,
            List<IssueLabelResponse> labels
    ) {
        return new IssueResponse(
                issue.getId(),
                workspaceId,
                projectId,
                issue.getIssueKey(),
                issue.getTitle(),
                issue.getDescription(),
                issue.getIssueType(),
                issue.getStatus(),
                issue.getPriority(),
                issue.getReporter().getId(),
                issue.getAssignee() != null ? issue.getAssignee().getId() : null,
                issue.getDueDate(),
                labels,
                issue.getCreatedAt(),
                issue.getUpdatedAt()
        );
    }

    private static Map<IssueStatus, String> buildDisplayNames() {
        Map<IssueStatus, String> names = new EnumMap<>(IssueStatus.class);
        names.put(IssueStatus.BACKLOG, "Backlog");
        names.put(IssueStatus.TODO, "To Do");
        names.put(IssueStatus.IN_PROGRESS, "In Progress");
        names.put(IssueStatus.IN_REVIEW, "In Review");
        names.put(IssueStatus.DONE, "Done");
        names.put(IssueStatus.CANCELLED, "Cancelled");
        return names;
    }
}
