package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.github.config.GitHubAppProperties;
import com.devpulse.backend.github.config.GitHubProperties;
import com.devpulse.backend.github.dto.ConnectGitHubRepositoryRequest;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import com.devpulse.backend.github.entity.GitHubWebhookDelivery;
import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import com.devpulse.backend.github.exception.InvalidGitHubRepositoryException;
import com.devpulse.backend.github.repository.GitHubInstallationRepository;
import com.devpulse.backend.github.repository.GitHubIssueReferenceRepository;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.github.repository.GitHubWebhookDeliveryRepository;
import com.devpulse.backend.github.repository.GitHubWebhookRetryHistoryRepository;
import com.devpulse.backend.github.service.GitHubRepositoryService;
import com.devpulse.backend.github.service.GitHubWebhookService;
import com.devpulse.backend.github.validation.GitHubUrlValidator;
import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.service.IssueActivityService;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.json.JsonMapper;

class GitHubValidationHardeningTest {

    private Validator validator;
    private GitHubWebhookDeliveryRepository deliveryRepository;
    private GitHubRepositoryConnectionRepository connectionRepository;
    private GitHubIssueReferenceRepository referenceRepository;
    private IssueRepository issueRepository;
    private IssueActivityService activityService;
    private OutboxEventService outboxEventService;
    private GitHubWebhookService webhookService;

    private UUID workspaceId;
    private UUID projectId;
    private UUID issueId;
    private GitHubRepositoryConnection connection;
    private Issue issue;

    @BeforeEach
    void setUp() throws Exception {
        validator = Validation.buildDefaultValidatorFactory().getValidator();

        deliveryRepository = mock(GitHubWebhookDeliveryRepository.class);
        connectionRepository = mock(GitHubRepositoryConnectionRepository.class);
        referenceRepository = mock(GitHubIssueReferenceRepository.class);
        issueRepository = mock(IssueRepository.class);
        activityService = mock(IssueActivityService.class);
        outboxEventService = mock(OutboxEventService.class);

        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return mock(TransactionStatus.class);
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };

        GitHubProperties properties = new GitHubProperties();
        webhookService = new GitHubWebhookService(
                deliveryRepository,
                mock(GitHubWebhookRetryHistoryRepository.class),
                connectionRepository,
                mock(GitHubInstallationRepository.class),
                referenceRepository,
                issueRepository,
                activityService,
                outboxEventService,
                JsonMapper.builder().build(),
                properties,
                txManager
        );

        workspaceId = UUID.randomUUID();
        projectId = UUID.randomUUID();
        issueId = UUID.randomUUID();

        User actor = new User("Admin", "admin@devpulse.local", "hashed");
        Workspace workspace = new Workspace("QA Workspace", "qa-ws", null, actor);
        setField(workspace, "id", workspaceId);
        Project project = new Project(workspace, "Core", "CORE", null, ProjectStatus.ACTIVE, actor);
        setField(project, "id", projectId);

        connection = new GitHubRepositoryConnection(
                project,
                123456L,
                "devpulse",
                "core-api",
                "devpulse/core-api",
                "https://github.com/devpulse/core-api",
                "main",
                null
        );

        issue = new Issue(
                project,
                "CORE-12",
                "Fix webhook URL validation",
                null,
                IssueType.TASK,
                IssueStatus.TODO,
                IssuePriority.MEDIUM,
                actor,
                null,
                null
        );
        setField(issue, "id", issueId);

        when(connectionRepository.findByGithubRepositoryIdAndActiveTrue(123456L))
                .thenReturn(Optional.of(connection));
        when(issueRepository.findByProjectIdAndIssueKeyIgnoreCase(projectId, "CORE-12"))
                .thenReturn(Optional.of(issue));
    }

    @Test
    void connectRequestAcceptsValidMatchingUrlAndCaseNormalization() {
        ConnectGitHubRepositoryRequest exact = new ConnectGitHubRepositoryRequest(
                123456L, "devpulse", "core-api", "https://github.com/devpulse/core-api", "main", null
        );
        ConnectGitHubRepositoryRequest caseNormalizedWithSlash = new ConnectGitHubRepositoryRequest(
                123456L, "DevPulse", "Core-API", "https://github.com/devpulse/core-api/", null, 42L
        );

        assertThat(validator.validate(exact)).isEmpty();
        assertThat(validator.validate(caseNormalizedWithSlash)).isEmpty();
    }

    @Test
    void connectRequestRejectsOwnerAndRepositoryMismatch() {
        ConnectGitHubRepositoryRequest ownerMismatch = new ConnectGitHubRepositoryRequest(
                123456L, "devpulse", "core-api", "https://github.com/other-org/core-api", null, null
        );
        ConnectGitHubRepositoryRequest repoMismatch = new ConnectGitHubRepositoryRequest(
                123456L, "devpulse", "core-api", "https://github.com/devpulse/other-repo", null, null
        );

        Set<ConstraintViolation<ConnectGitHubRepositoryRequest>> ownerViolations = validator.validate(ownerMismatch);
        assertThat(ownerViolations).extracting(v -> v.getPropertyPath().toString()).contains("htmlUrl");

        Set<ConstraintViolation<ConnectGitHubRepositoryRequest>> repoViolations = validator.validate(repoMismatch);
        assertThat(repoViolations).extracting(v -> v.getPropertyPath().toString()).contains("htmlUrl");
    }

    @Test
    void connectRequestRejectsHttpNonGitHubHostsAndMalformedUrls() {
        for (String badUrl : List.of(
                "http://github.com/devpulse/core-api",
                "https://gitlab.com/devpulse/core-api",
                "https://github.com/devpulse",
                "javascript:alert(1)",
                "not a url"
        )) {
            ConnectGitHubRepositoryRequest req = new ConnectGitHubRepositoryRequest(
                    123456L, "devpulse", "core-api", badUrl, null, null
            );
            assertThat(validator.validate(req))
                    .as("Expected validation failure for %s", badUrl)
                    .isNotEmpty();
        }
    }

    @Test
    void repositoryServiceEnforcesUrlConsistencyDefenseInDepth() {
        GitHubRepositoryConnectionRepository repoConnRepo = mock(GitHubRepositoryConnectionRepository.class);
        ProjectRepository projectRepo = mock(ProjectRepository.class);
        WorkspaceAuthorizationService authService = mock(WorkspaceAuthorizationService.class);
        OutboxEventService outbox = mock(OutboxEventService.class);
        GitHubRepositoryService service = new GitHubRepositoryService(
                repoConnRepo, projectRepo, authService, outbox, new GitHubAppProperties()
        );

        UUID actorId = UUID.randomUUID();
        when(authService.requireRole(workspaceId, actorId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER))
                .thenReturn(mock(WorkspaceMember.class));

        ConnectGitHubRepositoryRequest badReq = new ConnectGitHubRepositoryRequest(
                123456L, "devpulse", "core-api", "https://github.com/spoofed/core-api", null, null
        );

        assertThatThrownBy(() -> service.connectRepository(workspaceId, projectId, actorId, badReq))
                .isInstanceOf(InvalidGitHubRepositoryException.class)
                .hasMessageContaining("ownerLogin and repositoryName");
        verify(repoConnRepo, never()).saveAndFlush(any());
    }

    @Test
    void webhookUrlValidatorRejectsUnsafeSchemesHostsAndMalformedUrls() {
        assertThat(GitHubUrlValidator.isValidWebhookReferenceUrl("https://github.com/devpulse/core-api/commit/abc1234")).isTrue();
        assertThat(GitHubUrlValidator.isValidWebhookReferenceUrl("https://github.com/devpulse/core-api/pull/42")).isTrue();

        assertThat(GitHubUrlValidator.isValidWebhookReferenceUrl("http://github.com/devpulse/core-api/commit/abc1234")).isFalse();
        assertThat(GitHubUrlValidator.isValidWebhookReferenceUrl("javascript:alert(1)")).isFalse();
        assertThat(GitHubUrlValidator.isValidWebhookReferenceUrl("data:text/html,<script>alert(1)</script>")).isFalse();
        assertThat(GitHubUrlValidator.isValidWebhookReferenceUrl("https://evil.com/devpulse/core-api/commit/abc1234")).isFalse();
        assertThat(GitHubUrlValidator.isValidWebhookReferenceUrl("https://user@github.com/devpulse/core-api/commit/abc1234")).isFalse();
        assertThat(GitHubUrlValidator.isValidWebhookReferenceUrl("https://github.com:8443/devpulse/core-api/commit/abc1234")).isFalse();
        assertThat(GitHubUrlValidator.isValidWebhookReferenceUrl("https://github.com/devpulse/../evil")).isFalse();
        assertThat(GitHubUrlValidator.isValidWebhookReferenceUrl("not a url")).isFalse();
    }

    @Test
    void pushWebhookSkipsInvalidCommitUrlAndProcessesValidCommitUrl() throws Exception {
        UUID deliveryId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();
        GitHubWebhookDelivery delivery = new GitHubWebhookDelivery(
                "deliv-push-1",
                "push",
                123456L,
                Map.of(
                        "ref", "refs/heads/main",
                        "commits", List.of(
                                Map.of(
                                        "id", "bad1111",
                                        "message", "CORE-12 malicious commit link",
                                        "url", "javascript:alert(1)",
                                        "author", Map.of("username", "attacker")
                                ),
                                Map.of(
                                        "id", "good222",
                                        "message", "CORE-12 valid commit link",
                                        "url", "https://github.com/devpulse/core-api/commit/good222",
                                        "author", Map.of("username", "dev-alice")
                                )
                        )
                )
        );
        setField(delivery, "id", deliveryId);
        delivery.setStatus(WebhookDeliveryStatus.PROCESSING);
        delivery.setClaimToken(claimToken);

        when(deliveryRepository.findByIdForUpdate(deliveryId)).thenReturn(Optional.of(delivery));
        when(referenceRepository.insertIfAbsent(
                eq(issueId), eq(123456L), eq("COMMIT"), eq("good222"),
                any(), eq("https://github.com/devpulse/core-api/commit/good222"),
                eq("dev-alice"), eq("committed"), eq(null)
        )).thenReturn(1);

        boolean processed = webhookService.processClaimedDelivery(deliveryId, claimToken);

        assertThat(processed).isTrue();
        verify(referenceRepository, never()).insertIfAbsent(
                any(), any(Long.class), any(), eq("bad1111"), any(), any(), any(), any(), any()
        );
        verify(activityService).recordActivity(
                eq(issue), eq(null), eq("GitHub: dev-alice"),
                eq(IssueActivityType.GITHUB_COMMIT_LINKED),
                eq("linked GitHub commit good222"), any()
        );
    }

    @Test
    void pullRequestWebhookRejectsNonGitHubUrlAndAcceptsValidUrl() throws Exception {
        UUID badDeliveryId = UUID.randomUUID();
        UUID badClaimToken = UUID.randomUUID();
        GitHubWebhookDelivery badDelivery = new GitHubWebhookDelivery(
                "deliv-pr-bad",
                "pull_request",
                123456L,
                Map.of(
                        "action", "opened",
                        "pull_request", Map.of(
                                "number", 99,
                                "title", "CORE-12 spoofed PR",
                                "html_url", "https://evil.example.com/devpulse/core-api/pull/99",
                                "state", "open",
                                "merged", false,
                                "user", Map.of("login", "attacker")
                        )
                )
        );
        setField(badDelivery, "id", badDeliveryId);
        badDelivery.setStatus(WebhookDeliveryStatus.PROCESSING);
        badDelivery.setClaimToken(badClaimToken);

        when(deliveryRepository.findByIdForUpdate(badDeliveryId)).thenReturn(Optional.of(badDelivery));
        assertThat(webhookService.processClaimedDelivery(badDeliveryId, badClaimToken)).isTrue();
        verify(referenceRepository, never()).insertIfAbsent(
                any(), any(Long.class), any(), any(), any(), any(), any(), any(), any()
        );

        UUID goodDeliveryId = UUID.randomUUID();
        UUID goodClaimToken = UUID.randomUUID();
        GitHubWebhookDelivery goodDelivery = new GitHubWebhookDelivery(
                "deliv-pr-good",
                "pull_request",
                123456L,
                Map.of(
                        "action", "opened",
                        "pull_request", Map.of(
                                "number", 42,
                                "title", "CORE-12 valid PR",
                                "html_url", "https://github.com/devpulse/core-api/pull/42",
                                "state", "open",
                                "merged", false,
                                "user", Map.of("login", "dev-bob")
                        )
                )
        );
        setField(goodDelivery, "id", goodDeliveryId);
        goodDelivery.setStatus(WebhookDeliveryStatus.PROCESSING);
        goodDelivery.setClaimToken(goodClaimToken);

        when(deliveryRepository.findByIdForUpdate(goodDeliveryId)).thenReturn(Optional.of(goodDelivery));
        when(referenceRepository.insertIfAbsent(
                eq(issueId), eq(123456L), eq("PULL_REQUEST"), eq("42"),
                eq("CORE-12 valid PR"), eq("https://github.com/devpulse/core-api/pull/42"),
                eq("dev-bob"), eq("open"), eq(null)
        )).thenReturn(1);

        assertThat(webhookService.processClaimedDelivery(goodDeliveryId, goodClaimToken)).isTrue();
        verify(activityService).recordActivity(
                eq(issue), eq(null), eq("GitHub: dev-bob"),
                eq(IssueActivityType.GITHUB_PULL_REQUEST_OPENED),
                eq("opened GitHub PR #42"), any()
        );
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
