package com.devpulse.backend.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.dto.UpdateWorkspaceMemberQaRoleRequest;
import com.devpulse.backend.workspace.dto.WorkspaceMemberResponse;
import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import com.devpulse.backend.workspace.service.WorkspaceService;
import java.lang.reflect.Field;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

class WorkspaceMemberQaRoleServiceTest {

    private WorkspaceMemberRepository memberRepository;
    private WorkspaceAuthorizationService authService;
    private WorkspaceService workspaceService;

    private UUID workspaceId;
    private UUID adminUserId;
    private UUID targetUserId;
    private Workspace workspace;
    private WorkspaceMember targetMember;

    @BeforeEach
    void setUp() throws Exception {
        WorkspaceRepository workspaceRepository = mock(WorkspaceRepository.class);
        memberRepository = mock(WorkspaceMemberRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        authService = new WorkspaceAuthorizationService(memberRepository);
        OutboxEventService outboxEventService = mock(OutboxEventService.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        IssueAttachmentRepository attachmentRepository = mock(IssueAttachmentRepository.class);
        StorageCleanupTaskRepository cleanupRepository = mock(StorageCleanupTaskRepository.class);
        ProjectRepository projectRepository = mock(ProjectRepository.class);

        workspaceService = new WorkspaceService(
                workspaceRepository,
                memberRepository,
                userRepository,
                authService,
                outboxEventService,
                txManager,
                attachmentRepository,
                cleanupRepository,
                projectRepository
        );

        workspaceId = UUID.randomUUID();
        adminUserId = UUID.randomUUID();
        targetUserId = UUID.randomUUID();

        User adminUser = new User("Admin", "admin@devpulse.local", "hash");
        setId(adminUser, adminUserId);
        User targetUser = new User("Tester", "tester@devpulse.local", "hash");
        setId(targetUser, targetUserId);
        workspace = new Workspace("QA WS", "qa-ws", null, adminUser);
        setId(workspace, workspaceId);

        WorkspaceMember adminMember = new WorkspaceMember(workspace, adminUser, WorkspaceRole.ADMIN);
        targetMember = new WorkspaceMember(workspace, targetUser, WorkspaceRole.MEMBER);

        when(memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, adminUserId))
                .thenReturn(Optional.of(adminMember));
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, targetUserId))
                .thenReturn(Optional.of(targetMember));
        when(memberRepository.save(any(WorkspaceMember.class)))
                .thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void adminCanAssignExplicitQaRoleWithoutChangingWorkspaceRole() {
        WorkspaceMemberResponse response = workspaceService.updateMemberQaRole(
                workspaceId,
                adminUserId,
                targetUserId,
                new UpdateWorkspaceMemberQaRoleRequest(QaRole.QA_LEAD)
        );

        assertThat(response.role()).isEqualTo(WorkspaceRole.MEMBER);
        assertThat(response.qaRole()).isEqualTo(QaRole.QA_LEAD);
        assertThat(response.effectiveQaRole()).isEqualTo("QA_LEAD");
        verify(memberRepository).save(targetMember);
    }

    @Test
    void maintainerEvenWithQaLeadCannotAssignQaRoles() {
        UUID maintainerId = UUID.randomUUID();
        User maintainer = new User("Maint", "maint@devpulse.local", "hash");
        WorkspaceMember maintMember = new WorkspaceMember(workspace, maintainer, WorkspaceRole.MAINTAINER);
        maintMember.setQaRole(QaRole.QA_LEAD);
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, maintainerId))
                .thenReturn(Optional.of(maintMember));

        assertThatThrownBy(() -> workspaceService.updateMemberQaRole(
                workspaceId,
                maintainerId,
                targetUserId,
                new UpdateWorkspaceMemberQaRoleRequest(QaRole.QA)
        )).isInstanceOf(InsufficientWorkspaceRoleException.class);

        verify(memberRepository, never()).save(any());
    }

    private static void setId(Object entity, UUID id) throws Exception {
        Field idField = entity.getClass().getDeclaredField("id");
        idField.setAccessible(true);
        idField.set(entity, id);
    }
}
