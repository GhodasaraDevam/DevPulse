package com.devpulse.backend.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectService;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class ProjectServiceDeletionTest {

    private ProjectRepository projectRepository;
    private WorkspaceAuthorizationService authorizationService;
    private OutboxEventService outboxEventService;
    private IssueAttachmentRepository issueAttachmentRepository;
    private StorageCleanupTaskRepository storageCleanupTaskRepository;
    private ProjectService projectService;

    private UUID workspaceId;
    private UUID projectId;
    private UUID actorUserId;
    private Project project;

    @BeforeEach
    void setUp() throws Exception {
        projectRepository = mock(ProjectRepository.class);
        authorizationService = mock(WorkspaceAuthorizationService.class);
        outboxEventService = mock(OutboxEventService.class);
        issueAttachmentRepository = mock(IssueAttachmentRepository.class);
        storageCleanupTaskRepository = mock(StorageCleanupTaskRepository.class);

        projectService = new ProjectService(
                projectRepository,
                authorizationService,
                outboxEventService,
                issueAttachmentRepository,
                storageCleanupTaskRepository
        );

        workspaceId = UUID.randomUUID();
        projectId = UUID.randomUUID();
        actorUserId = UUID.randomUUID();

        User actor = new User("Admin User", "admin@devpulse.local", "hashed");
        Workspace workspace = new Workspace("QA Workspace", "qa-workspace", null, actor);
        WorkspaceMember membership = new WorkspaceMember(workspace, actor, WorkspaceRole.ADMIN);
        project = new Project(workspace, "Phase 16.4D", "P164D", "Test", ProjectStatus.ACTIVE, actor);
        setField(project, "id", projectId);

        when(authorizationService.requireRole(
                workspaceId,
                actorUserId,
                WorkspaceRole.ADMIN,
                WorkspaceRole.MAINTAINER
        )).thenReturn(membership);
        when(projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId))
                .thenReturn(Optional.of(project));
    }

    @Test
    @SuppressWarnings("unchecked")
    void deleteProjectCollectsKeysEnqueuesTasksAndEmitsOutboxBeforeCascadeDelete() {
        String key1 = "issues/11111111-1111-1111-1111-111111111111/aaa";
        String key2 = "issues/22222222-2222-2222-2222-222222222222/bbb";
        when(issueAttachmentRepository.findStorageKeysByProjectId(projectId))
                .thenReturn(List.of(key1, key2, key1, "  "));

        projectService.deleteProject(workspaceId, projectId, actorUserId);

        InOrder order = inOrder(
                issueAttachmentRepository,
                storageCleanupTaskRepository,
                outboxEventService,
                projectRepository
        );
        order.verify(issueAttachmentRepository).findStorageKeysByProjectId(projectId);
        order.verify(storageCleanupTaskRepository)
                .insertIgnoreConflict(eq(workspaceId), eq(projectId), eq(key1), any(Instant.class));
        order.verify(storageCleanupTaskRepository)
                .insertIgnoreConflict(eq(workspaceId), eq(projectId), eq(key2), any(Instant.class));

        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        order.verify(outboxEventService).recordEvent(
                eq(DomainEventTypes.AGGREGATE_PROJECT),
                eq(projectId),
                eq(DomainEventTypes.PROJECT_DELETED),
                payloadCaptor.capture()
        );
        order.verify(projectRepository).delete(project);
        order.verifyNoMoreInteractions();

        Map<String, Object> eventPayload = payloadCaptor.getValue();
        assertThat(eventPayload)
                .containsEntry("projectId", projectId.toString())
                .containsEntry("workspaceId", workspaceId.toString())
                .containsEntry("projectKey", "P164D")
                .containsEntry("name", "Phase 16.4D")
                .containsEntry("deletedByUserId", actorUserId.toString())
                .doesNotContainKey("storageKeys");
    }

    @Test
    void deleteProjectWithNoAttachmentsSkipsCleanupTaskInsert() {
        when(issueAttachmentRepository.findStorageKeysByProjectId(projectId)).thenReturn(List.of());

        projectService.deleteProject(workspaceId, projectId, actorUserId);

        verify(storageCleanupTaskRepository, never()).insertIgnoreConflict(any(), any(), any(), any());
        verify(outboxEventService).recordEvent(
                eq(DomainEventTypes.AGGREGATE_PROJECT),
                eq(projectId),
                eq(DomainEventTypes.PROJECT_DELETED),
                any()
        );
        verify(projectRepository).delete(project);
    }

    @Test
    void deleteProjectAbortsBeforeOutboxAndDeleteWhenCleanupTaskSaveFails() {
        when(issueAttachmentRepository.findStorageKeysByProjectId(projectId))
                .thenReturn(List.of("issues/111/key-1"));
        doThrow(new IllegalStateException("DB insert failed"))
                .when(storageCleanupTaskRepository)
                .insertIgnoreConflict(eq(workspaceId), eq(projectId), eq("issues/111/key-1"), any(Instant.class));

        assertThatThrownBy(() -> projectService.deleteProject(workspaceId, projectId, actorUserId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB insert failed");

        verify(outboxEventService, never()).recordEvent(any(), any(), any(), any());
        verify(projectRepository, never()).delete(any());
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
