package com.devpulse.backend.workspace;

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

import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository.WorkspaceAttachmentStorageKey;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import com.devpulse.backend.workspace.service.WorkspaceService;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;

class WorkspaceServiceDeletionTest {

    private WorkspaceRepository workspaceRepository;
    private WorkspaceMemberRepository workspaceMemberRepository;
    private UserRepository userRepository;
    private WorkspaceAuthorizationService authorizationService;
    private OutboxEventService outboxEventService;
    private PlatformTransactionManager transactionManager;
    private IssueAttachmentRepository issueAttachmentRepository;
    private StorageCleanupTaskRepository storageCleanupTaskRepository;
    private ProjectRepository projectRepository;
    private WorkspaceService workspaceService;

    private UUID workspaceId;
    private UUID actorUserId;
    private Workspace workspace;

    @BeforeEach
    void setUp() throws Exception {
        workspaceRepository = mock(WorkspaceRepository.class);
        workspaceMemberRepository = mock(WorkspaceMemberRepository.class);
        userRepository = mock(UserRepository.class);
        authorizationService = mock(WorkspaceAuthorizationService.class);
        outboxEventService = mock(OutboxEventService.class);
        transactionManager = mock(PlatformTransactionManager.class);
        issueAttachmentRepository = mock(IssueAttachmentRepository.class);
        storageCleanupTaskRepository = mock(StorageCleanupTaskRepository.class);
        projectRepository = mock(ProjectRepository.class);

        workspaceService = new WorkspaceService(
                workspaceRepository,
                workspaceMemberRepository,
                userRepository,
                authorizationService,
                outboxEventService,
                transactionManager,
                issueAttachmentRepository,
                storageCleanupTaskRepository,
                projectRepository
        );

        workspaceId = UUID.randomUUID();
        actorUserId = UUID.randomUUID();
        User actor = new User("Admin", "admin@devpulse.local", "hash");
        workspace = new Workspace("QA Workspace", "qa-workspace", null, actor);
        setField(workspace, "id", workspaceId);
        WorkspaceMember membership = new WorkspaceMember(workspace, actor, WorkspaceRole.ADMIN);

        when(authorizationService.requireAdmin(workspaceId, actorUserId)).thenReturn(membership);
        when(workspaceRepository.findByIdForUpdate(workspaceId)).thenReturn(Optional.of(workspace));
        when(projectRepository.findAllByWorkspaceIdOrderByIdAscForUpdate(workspaceId)).thenReturn(List.of());
    }

    @Test
    void deleteWorkspaceSchedulesUniqueCleanupTasksBeforeOutboxAndDelete() {
        UUID proj1 = UUID.randomUUID();
        UUID proj2 = UUID.randomUUID();
        String key1 = "issues/111/a.png";
        String key2 = "issues/222/b.pdf";

        when(issueAttachmentRepository.findStorageKeysByWorkspaceId(workspaceId))
                .thenReturn(List.of(
                        row(proj1, key1),
                        row(proj2, key2),
                        row(proj1, key1),
                        row(proj1, "   ")
                ));

        workspaceService.deleteWorkspace(workspaceId, actorUserId);

        InOrder order = inOrder(
                projectRepository,
                issueAttachmentRepository,
                storageCleanupTaskRepository,
                outboxEventService,
                workspaceRepository
        );
        order.verify(projectRepository).findAllByWorkspaceIdOrderByIdAscForUpdate(workspaceId);
        order.verify(issueAttachmentRepository).findStorageKeysByWorkspaceId(workspaceId);
        order.verify(storageCleanupTaskRepository)
                .insertIgnoreConflict(eq(workspaceId), eq(proj1), eq(key1), any(Instant.class));
        order.verify(storageCleanupTaskRepository)
                .insertIgnoreConflict(eq(workspaceId), eq(proj2), eq(key2), any(Instant.class));
        order.verify(outboxEventService).recordEvent(
                eq(DomainEventTypes.AGGREGATE_WORKSPACE),
                eq(workspaceId),
                eq(DomainEventTypes.WORKSPACE_DELETED),
                anyMap()
        );
        order.verify(workspaceRepository).delete(workspace);
        order.verifyNoMoreInteractions();
    }

    @Test
    void deleteWorkspaceWithNoAttachmentsSkipsCleanupInsert() {
        when(issueAttachmentRepository.findStorageKeysByWorkspaceId(workspaceId)).thenReturn(List.of());

        workspaceService.deleteWorkspace(workspaceId, actorUserId);

        verify(storageCleanupTaskRepository, never()).insertIgnoreConflict(any(), any(), any(), any());
        verify(outboxEventService).recordEvent(
                eq(DomainEventTypes.AGGREGATE_WORKSPACE),
                eq(workspaceId),
                eq(DomainEventTypes.WORKSPACE_DELETED),
                anyMap()
        );
        verify(workspaceRepository).delete(workspace);
    }

    @Test
    void deleteWorkspaceAbortsBeforeOutboxAndDeleteWhenCleanupInsertFails() {
        UUID proj1 = UUID.randomUUID();
        String key = "issues/111/a.png";
        when(issueAttachmentRepository.findStorageKeysByWorkspaceId(workspaceId))
                .thenReturn(List.of(row(proj1, key)));
        doThrow(new IllegalStateException("DB insert failed"))
                .when(storageCleanupTaskRepository)
                .insertIgnoreConflict(eq(workspaceId), eq(proj1), eq(key), any(Instant.class));

        assertThatThrownBy(() -> workspaceService.deleteWorkspace(workspaceId, actorUserId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DB insert failed");

        verify(outboxEventService, never()).recordEvent(any(), any(), any(), anyMap());
        verify(workspaceRepository, never()).delete(any());
    }

    private static WorkspaceAttachmentStorageKey row(UUID projectId, String storageKey) {
        return new WorkspaceAttachmentStorageKey() {
            @Override
            public UUID getProjectId() {
                return projectId;
            }

            @Override
            public String getStorageKey() {
                return storageKey;
            }
        };
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
