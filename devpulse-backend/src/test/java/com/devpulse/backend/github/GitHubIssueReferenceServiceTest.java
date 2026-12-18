package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.github.dto.GitHubIssueReferenceListResponse;
import com.devpulse.backend.github.entity.GitHubIssueReference;
import com.devpulse.backend.github.entity.GitHubReferenceType;
import com.devpulse.backend.github.repository.GitHubIssueReferenceRepository;
import com.devpulse.backend.github.service.GitHubIssueReferenceService;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueNotFoundException;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitHubIssueReferenceServiceTest {

    private GitHubIssueReferenceRepository referenceRepository;
    private ProjectRepository projectRepository;
    private IssueRepository issueRepository;
    private WorkspaceAuthorizationService authorizationService;
    private GitHubIssueReferenceService service;

    private UUID workspaceId;
    private UUID projectId;
    private UUID issueId;
    private UUID memberUserId;
    private Project project;
    private Issue issue;

    @BeforeEach
    void setUp() throws Exception {
        referenceRepository = mock(GitHubIssueReferenceRepository.class);
        projectRepository = mock(ProjectRepository.class);
        issueRepository = mock(IssueRepository.class);
        authorizationService = mock(WorkspaceAuthorizationService.class);
        service = new GitHubIssueReferenceService(
                referenceRepository,
                projectRepository,
                issueRepository,
                authorizationService
        );

        workspaceId = UUID.randomUUID();
        projectId = UUID.randomUUID();
        issueId = UUID.randomUUID();
        memberUserId = UUID.randomUUID();

        User actor = new User("Member User", "member@devpulse.local", "hashed");
        Workspace workspace = new Workspace("QA Workspace", "qa-ws", null, actor);
        setField(workspace, "id", workspaceId);
        project = new Project(workspace, "Core", "CORE", null, ProjectStatus.ACTIVE, actor);
        setField(project, "id", projectId);
        issue = new Issue(
                project,
                "CORE-15",
                "Expose GitHub references",
                null,
                IssueType.TASK,
                IssueStatus.IN_PROGRESS,
                IssuePriority.HIGH,
                actor,
                null,
                null
        );
        setField(issue, "id", issueId);

        when(authorizationService.requireMembership(workspaceId, memberUserId))
                .thenReturn(new WorkspaceMember(workspace, actor, WorkspaceRole.MEMBER));
        when(projectRepository.findByIdAndWorkspaceId(projectId, workspaceId))
                .thenReturn(Optional.of(project));
        when(issueRepository.findByIdAndProjectId(issueId, projectId))
                .thenReturn(Optional.of(issue));
    }

    @Test
    void authorizedMemberRetrievesEmptyListWhenNoReferencesExist() {
        when(referenceRepository.findByIssueIdOrderByCreatedAtDesc(issueId)).thenReturn(List.of());

        GitHubIssueReferenceListResponse response =
                service.listReferences(workspaceId, projectId, issueId, memberUserId);

        assertThat(response.items()).isEmpty();
    }

    @Test
    void authorizedMemberRetrievesCommitAndPullRequestReferencesAccurately() throws Exception {
        GitHubIssueReference prRef = new GitHubIssueReference(
                issue,
                123456L,
                GitHubReferenceType.PULL_REQUEST,
                "42",
                "CORE-15 implement references API",
                "https://github.com/devpulse/core-api/pull/42",
                "dev-alice",
                "merged"
        );
        setField(prRef, "id", UUID.randomUUID());
        prRef.setHeadSha("abc123def456");
        setField(prRef, "createdAt", Instant.parse("2026-12-12T10:00:00Z"));
        setField(prRef, "updatedAt", Instant.parse("2026-12-12T10:05:00Z"));

        GitHubIssueReference commitRef = new GitHubIssueReference(
                issue,
                123456L,
                GitHubReferenceType.COMMIT,
                "9876543210abcdef",
                "CORE-15 add unit tests",
                "https://github.com/devpulse/core-api/commit/9876543210abcdef",
                "dev-bob",
                "committed"
        );
        setField(commitRef, "id", UUID.randomUUID());
        setField(commitRef, "createdAt", Instant.parse("2026-12-12T09:50:00Z"));
        setField(commitRef, "updatedAt", Instant.parse("2026-12-12T09:50:00Z"));

        when(referenceRepository.findByIssueIdOrderByCreatedAtDesc(issueId))
                .thenReturn(List.of(prRef, commitRef));

        GitHubIssueReferenceListResponse response =
                service.listReferences(workspaceId, projectId, issueId, memberUserId);

        assertThat(response.items()).hasSize(2);
        assertThat(response.items().get(0).referenceType()).isEqualTo(GitHubReferenceType.PULL_REQUEST);
        assertThat(response.items().get(0).externalId()).isEqualTo("42");
        assertThat(response.items().get(0).state()).isEqualTo("merged");
        assertThat(response.items().get(0).headSha()).isEqualTo("abc123def456");
        assertThat(response.items().get(1).referenceType()).isEqualTo(GitHubReferenceType.COMMIT);
        assertThat(response.items().get(1).authorLogin()).isEqualTo("dev-bob");
    }

    @Test
    void rejectsNonMemberAccess() {
        UUID outsiderId = UUID.randomUUID();
        when(authorizationService.requireMembership(workspaceId, outsiderId))
                .thenThrow(new InsufficientWorkspaceRoleException("Not a workspace member"));

        assertThatThrownBy(() -> service.listReferences(workspaceId, projectId, issueId, outsiderId))
                .isInstanceOf(InsufficientWorkspaceRoleException.class);
        verify(referenceRepository, never()).findByIssueIdOrderByCreatedAtDesc(issueId);
    }

    @Test
    void rejectsCrossWorkspaceProjectAccess() {
        UUID otherWorkspaceId = UUID.randomUUID();
        when(authorizationService.requireMembership(otherWorkspaceId, memberUserId))
                .thenReturn(mock(WorkspaceMember.class));
        when(projectRepository.findByIdAndWorkspaceId(projectId, otherWorkspaceId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listReferences(otherWorkspaceId, projectId, issueId, memberUserId))
                .isInstanceOf(ProjectNotFoundException.class);
        verify(referenceRepository, never()).findByIssueIdOrderByCreatedAtDesc(issueId);
    }

    @Test
    void rejectsIssueBelongingToAnotherProject() {
        UUID otherIssueId = UUID.randomUUID();
        when(issueRepository.findByIdAndProjectId(otherIssueId, projectId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.listReferences(workspaceId, projectId, otherIssueId, memberUserId))
                .isInstanceOf(IssueNotFoundException.class);
        verify(referenceRepository, never()).findByIssueIdOrderByCreatedAtDesc(otherIssueId);
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
