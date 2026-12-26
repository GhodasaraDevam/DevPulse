package com.devpulse.backend.defect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.devpulse.backend.defect.dto.DefectTransitionRequest;
import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.entity.DefectEnvironment;
import com.devpulse.backend.defect.entity.DefectPriority;
import com.devpulse.backend.defect.entity.DefectProposedResolutionType;
import com.devpulse.backend.defect.entity.DefectSeverity;
import com.devpulse.backend.defect.entity.DefectStatus;
import com.devpulse.backend.defect.service.DefectTransitionPolicy;
import com.devpulse.backend.defect.service.InvalidDefectTransitionException;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.lang.reflect.Field;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DefectTransitionPolicyTest {

    private DefectTransitionPolicy policy;
    private Workspace workspace;
    private Project project;
    private User qaLeadUser;
    private User qaUser;
    private User devUser;
    private User otherDevUser;
    private User pmUser;
    private User adminUser;
    private User noneUser;
    private UUID qaLeadId;
    private UUID qaId;
    private UUID devId;
    private UUID otherDevId;
    private UUID pmId;
    private UUID adminId;
    private UUID noneId;

    @BeforeEach
    void setUp() throws Exception {
        policy = new DefectTransitionPolicy(new WorkspaceAuthorizationService(mock(WorkspaceMemberRepository.class)));
        qaLeadUser = user("QA Lead", "qalead@t.local", qaLeadId = UUID.randomUUID());
        qaUser = user("QA", "qa@t.local", qaId = UUID.randomUUID());
        devUser = user("Dev", "dev@t.local", devId = UUID.randomUUID());
        otherDevUser = user("Other Dev", "dev2@t.local", otherDevId = UUID.randomUUID());
        pmUser = user("PM", "pm@t.local", pmId = UUID.randomUUID());
        adminUser = user("Admin", "admin@t.local", adminId = UUID.randomUUID());
        noneUser = user("None", "none@t.local", noneId = UUID.randomUUID());
        workspace = new Workspace("WS", "ws", null, adminUser);
        project = new Project(workspace, "Proj", "PRJ", null, ProjectStatus.ACTIVE, adminUser);
    }

    @Test
    void resolvedToClosedIsAlwaysForbiddenEvenForAdmin() {
        Defect defect = newDefect(DefectStatus.RESOLVED);
        defect.setLastResolvedBy(devUser);

        assertThatThrownBy(() -> policy.validateTransition(
                defect, member(adminUser, WorkspaceRole.ADMIN, QaRole.NONE), adminId,
                req(DefectStatus.CLOSED, null, null, null, null, null, null)
        )).isInstanceOf(InvalidDefectTransitionException.class)
                .hasMessageContaining("RESOLVED to CLOSED is forbidden");
    }

    @Test
    void strictSeparationOfDutiesBlocksResolverAdminFromVerifying() {
        Defect defect = newDefect(DefectStatus.RESOLVED);
        defect.setLastResolvedBy(adminUser);

        assertThatThrownBy(() -> policy.validateTransition(
                defect, member(adminUser, WorkspaceRole.ADMIN, QaRole.NONE), adminId,
                req(DefectStatus.VERIFIED, null, null, null, null, null, null)
        )).isInstanceOf(InsufficientWorkspaceRoleException.class)
                .hasMessageContaining("Separation of duties");
    }

    @Test
    void strictSeparationOfDutiesBlocksProposerFromConfirmingPendingQaReview() {
        Defect defect = newDefect(DefectStatus.PENDING_QA_REVIEW);
        defect.setProposedResolutionType(DefectProposedResolutionType.NOT_A_BUG);
        defect.setProposedResolutionBy(qaLeadUser);

        assertThatThrownBy(() -> policy.validateTransition(
                defect, member(qaLeadUser, WorkspaceRole.MEMBER, QaRole.QA_LEAD), qaLeadId,
                req(DefectStatus.NOT_A_BUG, null, null, null, null, null, null)
        )).isInstanceOf(InsufficientWorkspaceRoleException.class)
                .hasMessageContaining("Separation of duties");

        assertThatCode(() -> policy.validateTransition(
                defect, member(qaUser, WorkspaceRole.MEMBER, QaRole.QA), qaId,
                req(DefectStatus.NOT_A_BUG, null, null, null, null, null, null)
        )).doesNotThrowAnyException();
    }

    @Test
    void developerCannotDirectlyFinalizeNotABugOrCannotReproduce() {
        Defect triaged = newDefect(DefectStatus.TRIAGED);
        triaged.setAssignee(devUser);
        assertThatThrownBy(() -> policy.validateTransition(
                triaged, member(devUser, WorkspaceRole.MEMBER, QaRole.DEVELOPER), devId,
                req(DefectStatus.NOT_A_BUG, null, "Not a real bug per spec", null, null, null, null)
        )).isInstanceOf(InsufficientWorkspaceRoleException.class);

        Defect inProgress = newDefect(DefectStatus.IN_PROGRESS);
        inProgress.setAssignee(devUser);
        assertThatThrownBy(() -> policy.validateTransition(
                inProgress, member(devUser, WorkspaceRole.MEMBER, QaRole.DEVELOPER), devId,
                req(DefectStatus.CANNOT_REPRODUCE, null, "Cannot reproduce locally", null, null, null, null)
        )).isInstanceOf(InvalidDefectTransitionException.class);
    }

    @Test
    void developerMustUsePendingQaReviewWithProposalAndNotes() {
        Defect inProgress = newDefect(DefectStatus.IN_PROGRESS);
        inProgress.setAssignee(devUser);

        assertThatCode(() -> policy.validateTransition(
                inProgress, member(devUser, WorkspaceRole.MEMBER, QaRole.DEVELOPER), devId,
                req(DefectStatus.PENDING_QA_REVIEW, null, "Cannot repro on 1.4.2 build", null,
                        DefectProposedResolutionType.CANNOT_REPRODUCE, null, null)
        )).doesNotThrowAnyException();

        assertThatThrownBy(() -> policy.validateTransition(
                inProgress, member(devUser, WorkspaceRole.MEMBER, QaRole.DEVELOPER), devId,
                req(DefectStatus.PENDING_QA_REVIEW, null, "Cannot repro on 1.4.2 build", null, null, null, null)
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("proposedResolutionType");
    }

    @Test
    void onlyAssignedDeveloperOrAdminCanStartAndResolve() {
        Defect triaged = newDefect(DefectStatus.TRIAGED);
        triaged.setAssignee(devUser);

        assertThatThrownBy(() -> policy.validateTransition(
                triaged, member(otherDevUser, WorkspaceRole.MEMBER, QaRole.DEVELOPER), otherDevId,
                req(DefectStatus.IN_PROGRESS, null, null, null, null, null, null)
        )).isInstanceOf(InsufficientWorkspaceRoleException.class);

        assertThatCode(() -> policy.validateTransition(
                triaged, member(devUser, WorkspaceRole.MEMBER, QaRole.DEVELOPER), devId,
                req(DefectStatus.IN_PROGRESS, null, null, null, null, null, null)
        )).doesNotThrowAnyException();

        Defect inProgress = newDefect(DefectStatus.IN_PROGRESS);
        inProgress.setAssignee(devUser);
        assertThatThrownBy(() -> policy.validateTransition(
                inProgress, member(devUser, WorkspaceRole.MEMBER, QaRole.DEVELOPER), devId,
                req(DefectStatus.RESOLVED, null, "Fixed null pointer check", null, null, null, null)
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fixedInBuild");

        assertThatCode(() -> policy.validateTransition(
                inProgress, member(devUser, WorkspaceRole.MEMBER, QaRole.DEVELOPER), devId,
                req(DefectStatus.RESOLVED, null, "Fixed null pointer check", "1.5.0", null, null, null)
        )).doesNotThrowAnyException();
    }

    @Test
    void triageRequiresAssigneeAndQaLeadPmOrAdmin() {
        Defect fresh = newDefect(DefectStatus.NEW);

        assertThatThrownBy(() -> policy.validateTransition(
                fresh, member(qaUser, WorkspaceRole.MEMBER, QaRole.QA), qaId,
                req(DefectStatus.TRIAGED, null, null, null, null, null, devId)
        )).isInstanceOf(InsufficientWorkspaceRoleException.class);

        assertThatThrownBy(() -> policy.validateTransition(
                fresh, member(qaLeadUser, WorkspaceRole.MEMBER, QaRole.QA_LEAD), qaLeadId,
                req(DefectStatus.TRIAGED, null, null, null, null, null, null)
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("assigneeId");

        assertThatCode(() -> policy.validateTransition(
                fresh, member(pmUser, WorkspaceRole.MEMBER, QaRole.PROJECT_MANAGER), pmId,
                req(DefectStatus.TRIAGED, null, null, null, null, null, devId)
        )).doesNotThrowAnyException();
    }

    @Test
    void closedAndDuplicateReopenOnlyByQaLeadOrAdminWithReason() {
        Defect closed = newDefect(DefectStatus.CLOSED);
        assertThatThrownBy(() -> policy.validateTransition(
                closed, member(qaUser, WorkspaceRole.MEMBER, QaRole.QA), qaId,
                req(DefectStatus.REOPENED, "Regression observed in prod", null, null, null, null, null)
        )).isInstanceOf(InsufficientWorkspaceRoleException.class);

        assertThatCode(() -> policy.validateTransition(
                closed, member(qaLeadUser, WorkspaceRole.MEMBER, QaRole.QA_LEAD), qaLeadId,
                req(DefectStatus.REOPENED, "Regression observed in prod", null, null, null, null, null)
        )).doesNotThrowAnyException();

        assertThatThrownBy(() -> policy.validateTransition(
                closed, member(qaLeadUser, WorkspaceRole.MEMBER, QaRole.QA_LEAD), qaLeadId,
                req(DefectStatus.REOPENED, "short", null, null, null, null, null)
        )).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noneRoleCannotPerformAnyTransition() {
        Defect fresh = newDefect(DefectStatus.NEW);
        assertThatThrownBy(() -> policy.validateTransition(
                fresh, member(noneUser, WorkspaceRole.MEMBER, QaRole.NONE), noneId,
                req(DefectStatus.NOT_A_BUG, null, "Trying to close as NONE role", null, null, null, null)
        )).isInstanceOf(InsufficientWorkspaceRoleException.class);
    }

    @Test
    void duplicateRequiresTargetIdAndNotes() {
        Defect fresh = newDefect(DefectStatus.NEW);
        assertThatThrownBy(() -> policy.validateTransition(
                fresh, member(qaUser, WorkspaceRole.MEMBER, QaRole.QA), qaId,
                req(DefectStatus.DUPLICATE, null, "Matches existing defect", null, null, null, null)
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicateOfDefectId");

        assertThatCode(() -> policy.validateTransition(
                fresh, member(qaUser, WorkspaceRole.MEMBER, QaRole.QA), qaId,
                req(DefectStatus.DUPLICATE, null, "Matches existing defect", null, null, UUID.randomUUID(), null)
        )).doesNotThrowAnyException();
    }

    @Test
    void verifiedAllowsClosedAndReopenedAndIsTransitionAllowedMatchesMatrix() {
        Defect verified = newDefect(DefectStatus.VERIFIED);
        assertThatCode(() -> policy.validateTransition(
                verified, member(qaUser, WorkspaceRole.MEMBER, QaRole.QA), qaId,
                req(DefectStatus.CLOSED, null, null, null, null, null, null)
        )).doesNotThrowAnyException();

        assertThat(policy.isTransitionAllowed(DefectStatus.RESOLVED, DefectStatus.CLOSED)).isFalse();
        assertThat(policy.isTransitionAllowed(DefectStatus.RESOLVED, DefectStatus.VERIFIED)).isTrue();
        assertThat(policy.isTransitionAllowed(DefectStatus.VERIFIED, DefectStatus.CLOSED)).isTrue();
        assertThat(policy.isTransitionAllowed(DefectStatus.NEW, DefectStatus.CLOSED)).isFalse();
    }

    private Defect newDefect(DefectStatus status) {
        Defect d = new Defect(
                workspace, project, "PRJ-DEF-1", "Bug title", "Desc", "Auth",
                DefectEnvironment.QA, null, "1.0.0", "Steps", "Exp", "Act",
                DefectSeverity.MAJOR, DefectPriority.HIGH, qaUser, qaUser.getFullName(),
                null, null, null, null
        );
        d.setStatus(status);
        return d;
    }

    private WorkspaceMember member(User user, WorkspaceRole wsRole, QaRole qaRole) {
        WorkspaceMember m = new WorkspaceMember(workspace, user, wsRole);
        m.setQaRole(qaRole);
        return m;
    }

    private DefectTransitionRequest req(
            DefectStatus target,
            String reason,
            String resolutionNotes,
            String fixedInBuild,
            DefectProposedResolutionType proposed,
            UUID duplicateOf,
            UUID assigneeId
    ) {
        return new DefectTransitionRequest(0L, target, reason, resolutionNotes, fixedInBuild, proposed, duplicateOf, assigneeId, null);
    }

    private static User user(String name, String email, UUID id) throws Exception {
        User u = new User(name, email, "hash");
        Field f = User.class.getDeclaredField("id");
        f.setAccessible(true);
        f.set(u, id);
        return u;
    }
}
