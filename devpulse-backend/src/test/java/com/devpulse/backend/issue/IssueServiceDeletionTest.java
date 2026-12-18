package com.devpulse.backend.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.issue.activity.service.IssueActivityService;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueLabelAssignmentRepository;
import com.devpulse.backend.issue.repository.IssueLabelRepository;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueKeyGeneratorService;
import com.devpulse.backend.issue.service.IssueService;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class IssueServiceDeletionTest {

    private IssueRepository issueRepository;
    private IssueLabelRepository issueLabelRepository;
    private IssueLabelAssignmentRepository assignmentRepository;
    private ProjectRepository projectRepository;
    private WorkspaceMemberRepository workspaceMemberRepository;
    private WorkspaceAuthorizationService authorizationService;
    private IssueKeyGeneratorService keyGeneratorService;
    private IssueActivityService activityService;
    private OutboxEventService outboxEventService;
    private IssueAttachmentRepository issueAttachmentRepository;
    private StorageCleanupTaskRepository storageCleanupTaskRepository;
    private IssueService issueService;

    private UUID workspaceId;
    private UUID projectId;
    private UUID issueId;
    private UUID actorUserId;
    private Issue issue;

    @BeforeEach
    void setUp() throws Exception {
        issueRepository = mock(IssueRepository.class);
        issueLabelRepository = mock(IssueLabelRepository.class);
        assignmentRepository = mock(IssueLabelAssignmentRepository.class);
        projectRepository = mock(ProjectRepository.class);
        workspaceMemberRepository = mock(WorkspaceMemberRepository.class);
        authorizationService = mock(WorkspaceAuthorizationService.class);
        keyGeneratorService = mock(IssueKeyGeneratorService.class);
        activityService = mock(IssueActivityService.class);
        outboxEventService = mock(OutboxEventService.class);
        issueAttachmentRepository = mock(IssueAttachmentRepository.class);
        storageCleanupTaskRepository = mock(StorageCleanupTaskRepository.class);

        issueService = new IssueService(
                issueRepository,
                issueLabelRepository,
                assignmentRepository,
                projectRepository,
                workspaceMemberRepository,
                authorizationService,
                keyGeneratorService,
                activityService,
                outboxEventService,
                issueAttachmentRepository,
                storageCleanupTaskRepository
        );

        workspaceId = UUID.randomUUID();
        projectId = UUID.randomUUID();
        issueId = UUID.randomUUID();
        actorUserId = UUID.randomUUID();

        User actor = new User("Admin User", "admin@devpulse.local", "hashed");
        Workspace workspace = new Workspace("QA Workspace", "qa-workspace", null, actor);
        WorkspaceMember membership = new WorkspaceMember(workspace, actor, WorkspaceRole.ADMIN);
        Project project = new Project(workspace, "Phase 16.16B", "P1616", "Test", ProjectStatus.ACTIVE, actor);
        setField(project, "id", projectId);

        issue = new Issue(
                project,
                "P1616-1",
                "Delete issue with attachments",
                null,
                IssueType.TASK,
                IssueStatus.TODO,
                IssuePriority.MEDIUM,
                actor,
                null,
                null
        );
        setField(issue, "id", issueId);

        when(authorizationService.requireRole(
                workspaceId,
                actorUserId,
                WorkspaceRole.ADMIN,
                WorkspaceRole.MAINTAINER
        )).thenReturn(membership);
        when(projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId))
                .thenReturn(Optional.of(project));
        when(issueRepository.findByIdAndProjectId(issueId, projectId))
                .thenReturn(Optional.of(issue));
    }

    @Test
    void deleteIssueSchedulesCleanupTasksForUniqueKeysBeforeDeletingIssue() {
        String key1 = "workspaces/" + workspaceId + "/projects/" + projectId + "/issues/" + issueId + "/a.png";
        String key2 = "workspaces/" + workspaceId + "/projects/" + projectId + "/issues/" + issueId + "/b.pdf";
        when(issueAttachmentRepository.findStorageKeysByIssueId(issueId))
                .thenReturn(List.of(key1, key2, key1, "  "));

        issueService.deleteIssue(workspaceId, projectId, issueId, actorUserId);

        InOrder order = inOrder(
                issueAttachmentRepository,
                storageCleanupTaskRepository,
                outboxEventService,
                issueRepository
        );
        order.verify(issueAttachmentRepository).findStorageKeysByIssueId(issueId);
        order.verify(storageCleanupTaskRepository)
                .insertIgnoreConflict(eq(workspaceId), eq(projectId), eq(key1), any(Instant.class));
        order.verify(storageCleanupTaskRepository)
                .insertIgnoreConflict(eq(workspaceId), eq(projectId), eq(key2), any(Instant.class));
        order.verify(outboxEventService).recordEvent(
                eq(DomainEventTypes.AGGREGATE_ISSUE),
                eq(issueId),
                eq(DomainEventTypes.ISSUE_DELETED),
                anyMap()
        );
        order.verify(issueRepository).delete(issue);
        order.verifyNoMoreInteractions();
    }

    @Test
    void deleteIssueSkipsCleanupSchedulingWhenIssueHasNoAttachments() {
        when(issueAttachmentRepository.findStorageKeysByIssueId(issueId))
                .thenReturn(List.of());

        issueService.deleteIssue(workspaceId, projectId, issueId, actorUserId);

        verify(storageCleanupTaskRepository, never()).insertIgnoreConflict(any(), any(), any(), any());
        verify(outboxEventService).recordEvent(
                eq(DomainEventTypes.AGGREGATE_ISSUE),
                eq(issueId),
                eq(DomainEventTypes.ISSUE_DELETED),
                anyMap()
        );
        verify(issueRepository).delete(issue);
    }

    @Test
    void deleteIssueDoesNotDeleteIssueWhenCleanupTaskSchedulingFails() {
        String key = "workspaces/" + workspaceId + "/projects/" + projectId + "/issues/" + issueId + "/a.png";
        when(issueAttachmentRepository.findStorageKeysByIssueId(issueId)).thenReturn(List.of(key));
        doThrow(new RuntimeException("DB write failed"))
                .when(storageCleanupTaskRepository)
                .insertIgnoreConflict(eq(workspaceId), eq(projectId), eq(key), any(Instant.class));

        assertThatThrownBy(() -> issueService.deleteIssue(workspaceId, projectId, issueId, actorUserId))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("DB write failed");

        verify(issueRepository, never()).delete(any(Issue.class));
        verify(outboxEventService, never()).recordEvent(any(), any(), any(), anyMap());
        assertThat(issue.getId()).isEqualTo(issueId);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
