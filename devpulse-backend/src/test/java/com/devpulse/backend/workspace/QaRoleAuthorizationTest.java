package com.devpulse.backend.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import com.devpulse.backend.workspace.service.WorkspaceNotFoundException;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QaRoleAuthorizationTest {

    private WorkspaceMemberRepository memberRepository;
    private WorkspaceAuthorizationService authService;

    private UUID workspaceId;
    private UUID userId;
    private Workspace workspace;
    private User user;

    @BeforeEach
    void setUp() {
        memberRepository = mock(WorkspaceMemberRepository.class);
        authService = new WorkspaceAuthorizationService(memberRepository);
        workspaceId = UUID.randomUUID();
        userId = UUID.randomUUID();
        user = new User("Test User", "test@devpulse.local", "hash");
        workspace = new Workspace("WS", "ws", null, user);
    }

    @Test
    void qaRoleEnumContainsExactFiveValuesWithoutAdmin() {
        assertThat(Arrays.stream(QaRole.values()).map(Enum::name))
                .containsExactly("NONE", "QA", "QA_LEAD", "DEVELOPER", "PROJECT_MANAGER")
                .doesNotContain("ADMIN");
    }

    @Test
    void newWorkspaceMemberDefaultsToQaRoleNone() {
        WorkspaceMember member = new WorkspaceMember(workspace, user, WorkspaceRole.MEMBER);
        assertThat(member.getQaRole()).isEqualTo(QaRole.NONE);
    }

    @Test
    void setQaRoleRejectsNull() {
        WorkspaceMember member = new WorkspaceMember(workspace, user, WorkspaceRole.MEMBER);
        assertThatThrownBy(() -> member.setQaRole(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be null");
    }

    @Test
    void effectiveQaRoleGrantsAdminOnlyToWorkspaceAdmin() {
        WorkspaceMember wsAdmin = new WorkspaceMember(workspace, user, WorkspaceRole.ADMIN);
        wsAdmin.setQaRole(QaRole.NONE);
        assertThat(authService.isQaAdmin(wsAdmin)).isTrue();
        assertThat(authService.effectiveQaRole(wsAdmin)).isEqualTo("ADMIN");

        WorkspaceMember maintainerLead = new WorkspaceMember(workspace, user, WorkspaceRole.MAINTAINER);
        maintainerLead.setQaRole(QaRole.QA_LEAD);
        assertThat(authService.isQaAdmin(maintainerLead)).isFalse();
        assertThat(authService.effectiveQaRole(maintainerLead)).isEqualTo("QA_LEAD");

        WorkspaceMember memberNone = new WorkspaceMember(workspace, user, WorkspaceRole.MEMBER);
        assertThat(authService.isQaAdmin(memberNone)).isFalse();
        assertThat(authService.effectiveQaRole(memberNone)).isEqualTo("NONE");
    }

    @Test
    void requireQaRoleAllowsMatchingExplicitRoleAndWorkspaceAdmin() {
        WorkspaceMember qaMember = new WorkspaceMember(workspace, user, WorkspaceRole.MEMBER);
        qaMember.setQaRole(QaRole.QA);
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId))
                .thenReturn(Optional.of(qaMember));

        assertThat(authService.requireQaRole(workspaceId, userId, QaRole.QA, QaRole.QA_LEAD))
                .isSameAs(qaMember);
        assertThatThrownBy(() -> authService.requireQaRole(workspaceId, userId, QaRole.DEVELOPER))
                .isInstanceOf(InsufficientWorkspaceRoleException.class);

        WorkspaceMember wsAdmin = new WorkspaceMember(workspace, user, WorkspaceRole.ADMIN);
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId))
                .thenReturn(Optional.of(wsAdmin));
        assertThat(authService.requireQaRole(workspaceId, userId, QaRole.DEVELOPER))
                .isSameAs(wsAdmin);
    }

    @Test
    void requireQaRoleRejectsNoneAndNonMembers() {
        WorkspaceMember noneMember = new WorkspaceMember(workspace, user, WorkspaceRole.MEMBER);
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId))
                .thenReturn(Optional.of(noneMember));

        assertThatThrownBy(() -> authService.requireQaRole(workspaceId, userId, QaRole.QA))
                .isInstanceOf(InsufficientWorkspaceRoleException.class);

        when(memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> authService.requireQaRole(workspaceId, userId, QaRole.QA))
                .isInstanceOf(WorkspaceNotFoundException.class);
    }

    @Test
    void requireCanVerifyDefectStrictlyBlocksSelfVerificationEvenForAdmin() {
        WorkspaceMember wsAdmin = new WorkspaceMember(workspace, user, WorkspaceRole.ADMIN);
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId))
                .thenReturn(Optional.of(wsAdmin));

        assertThatThrownBy(() -> authService.requireCanVerifyDefect(workspaceId, userId, userId))
                .isInstanceOf(InsufficientWorkspaceRoleException.class)
                .hasMessageContaining("Separation of duties");

        UUID otherResolverId = UUID.randomUUID();
        assertThat(authService.requireCanVerifyDefect(workspaceId, userId, otherResolverId))
                .isSameAs(wsAdmin);
    }

    @Test
    void requireCanConfirmPendingReviewStrictlyBlocksProposerEvenForAdmin() {
        WorkspaceMember wsAdmin = new WorkspaceMember(workspace, user, WorkspaceRole.ADMIN);
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId))
                .thenReturn(Optional.of(wsAdmin));

        assertThatThrownBy(() -> authService.requireCanConfirmPendingReview(workspaceId, userId, userId))
                .isInstanceOf(InsufficientWorkspaceRoleException.class)
                .hasMessageContaining("Separation of duties");

        UUID otherProposerId = UUID.randomUUID();
        assertThat(authService.requireCanConfirmPendingReview(workspaceId, userId, otherProposerId))
                .isSameAs(wsAdmin);
    }

    @Test
    void requireCanVerifyDefectRejectsDeveloperAndNone() {
        WorkspaceMember devMember = new WorkspaceMember(workspace, user, WorkspaceRole.MEMBER);
        devMember.setQaRole(QaRole.DEVELOPER);
        when(memberRepository.findByIdWorkspaceIdAndIdUserId(workspaceId, userId))
                .thenReturn(Optional.of(devMember));

        assertThatThrownBy(() -> authService.requireCanVerifyDefect(workspaceId, userId, UUID.randomUUID()))
                .isInstanceOf(InsufficientWorkspaceRoleException.class);
    }
}
