package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.github.app.GitHubAppApiClient;
import com.devpulse.backend.github.app.GitHubAppInstallationInfo;
import com.devpulse.backend.github.app.GitHubInstallationRepositoryPage;
import com.devpulse.backend.github.app.GitHubInstallationRepositorySummary;
import com.devpulse.backend.github.app.GitHubInstallationToken;
import com.devpulse.backend.github.entity.GitHubAppInstallState;
import com.devpulse.backend.github.entity.GitHubConnectionMode;
import com.devpulse.backend.github.entity.GitHubInstallation;
import com.devpulse.backend.github.entity.GitHubInstallationStatus;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import com.devpulse.backend.github.repository.GitHubAppInstallStateRepository;
import com.devpulse.backend.github.repository.GitHubInstallationRepository;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_POSTGRES_URL:jdbc:postgresql://localhost:5434/devpulse_isolated_test}",
        "spring.datasource.username=${TEST_POSTGRES_USER:test_user}",
        "spring.datasource.password=${TEST_POSTGRES_PASSWORD:test_pass}",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "app.auth.jwt.secret=isolated-test-jwt-secret-key-min-32-bytes-long",
        "app.github.webhook-secret=isolated-test-github-webhook-secret",
        "app.github.app.enabled=true",
        "app.github.app.app-id=123456",
        "app.github.app.app-slug=devpulse-test-app",
        "app.github.app.private-key-pem=SYNTHETIC-TEST-PEM-IGNORED-BY-MOCKED-CLIENT",
        "app.github.app.manual-connection-enabled=true",
        "app.storage.endpoint=${TEST_MINIO_ENDPOINT:http://localhost:19000}",
        "app.storage.access-key=${TEST_MINIO_ACCESS_KEY:isolated-access}",
        "app.storage.secret-key=${TEST_MINIO_SECRET_KEY:isolated-secret}",
        "app.outbox.enabled=false",
        "app.github.worker-enabled=false",
        "app.storage.cleanup.enabled=false",
        "app.websocket.bridge-enabled=false",
        "app.notification.consumer-enabled=false",
        "app.websocket.allowed-origins=http://localhost:5173",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
class GitHubAppInstallationPostgresIntegrationTest {

    @MockitoBean
    private S3Client s3Client;

    @MockitoBean
    private GitHubAppApiClient apiClient;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceMemberRepository workspaceMemberRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private GitHubInstallationRepository installationRepository;

    @Autowired
    private GitHubAppInstallStateRepository installStateRepository;

    @Autowired
    private GitHubRepositoryConnectionRepository connectionRepository;

    @Autowired
    private JsonMapper jsonMapper;

    private MockMvc mockMvc;
    private TransactionTemplate txTemplate;
    private User adminUser;
    private User maintainerUser;
    private User memberUser;
    private User outsiderUser;
    private Workspace workspaceA;
    private Workspace workspaceB;
    private Project projectA1;
    private Project projectA2;
    private Project projectB1;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        txTemplate = new TransactionTemplate(transactionManager);
        reset(apiClient);

        jdbcTemplate.execute("""
                TRUNCATE TABLE
                    github_app_install_states,
                    github_webhook_retry_history,
                    github_webhook_deliveries,
                    github_issue_references,
                    github_repositories,
                    github_installations,
                    outbox_events,
                    issue_activities,
                    issues,
                    projects,
                    workspace_members,
                    workspaces,
                    users
                CASCADE
                """);

        adminUser = userRepository.saveAndFlush(new User("Admin", "admin@devpulse.local", "pw"));
        maintainerUser = userRepository.saveAndFlush(new User("Maintainer", "maint@devpulse.local", "pw"));
        memberUser = userRepository.saveAndFlush(new User("Member", "member@devpulse.local", "pw"));
        outsiderUser = userRepository.saveAndFlush(new User("Outsider", "outsider@devpulse.local", "pw"));

        workspaceA = workspaceRepository.saveAndFlush(new Workspace("WS A", "ws-a", null, adminUser));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspaceA, adminUser, WorkspaceRole.ADMIN));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspaceA, maintainerUser, WorkspaceRole.MAINTAINER));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspaceA, memberUser, WorkspaceRole.MEMBER));

        workspaceB = workspaceRepository.saveAndFlush(new Workspace("WS B", "ws-b", null, outsiderUser));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspaceB, outsiderUser, WorkspaceRole.ADMIN));

        projectA1 = projectRepository.saveAndFlush(
                new Project(workspaceA, "Proj A1", "PA1", null, ProjectStatus.ACTIVE, adminUser)
        );
        projectA2 = projectRepository.saveAndFlush(
                new Project(workspaceA, "Proj A2", "PA2", null, ProjectStatus.ACTIVE, adminUser)
        );
        projectB1 = projectRepository.saveAndFlush(
                new Project(workspaceB, "Proj B1", "PB1", null, ProjectStatus.ACTIVE, outsiderUser)
        );
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.execute("""
                TRUNCATE TABLE
                    github_app_install_states,
                    github_webhook_retry_history,
                    github_webhook_deliveries,
                    github_issue_references,
                    github_repositories,
                    github_installations,
                    outbox_events,
                    issue_activities,
                    issues,
                    projects,
                    workspace_members,
                    workspaces,
                    users
                CASCADE
                """);
    }

    @Test
    void initiationEnforcesRbacWorkspaceScopingAndHashOnlyPersistence() throws Exception {
        // MEMBER and outsider are forbidden
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA1.getId() + "/github/app/install-url")
                        .with(jwt().jwt(j -> j.subject(memberUser.getId().toString()))))
                .andExpect(status().isForbidden());

        // Non-member outsider receives 404 (prevents workspace enumeration)
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA1.getId() + "/github/app/install-url")
                        .with(jwt().jwt(j -> j.subject(outsiderUser.getId().toString()))))
                .andExpect(status().isNotFound());

        // Cross-workspace project returns 404
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectB1.getId() + "/github/app/install-url")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString()))))
                .andExpect(status().isNotFound());

        // ADMIN and MAINTAINER succeed with distinct random states stored only as SHA-256 hashes
        String state1 = initiateAndExtractState(adminUser, workspaceA, projectA1);
        String state2 = initiateAndExtractState(maintainerUser, workspaceA, projectA1);
        assertThat(state1).isNotBlank().isNotEqualTo(state2);

        List<GitHubAppInstallState> states = installStateRepository.findAll();
        assertThat(states).hasSize(2);
        assertThat(states).extracting(GitHubAppInstallState::getStateHash)
                .containsExactlyInAnyOrder(sha256Hex(state1), sha256Hex(state2));
        assertThat(states).noneMatch(s -> s.getStateHash().equals(state1) || s.getStateHash().equals(state2));
    }

    @Test
    void callbackValidatesUserRoleExpiryConcurrencySuspendedAndWorkspaceConflict() throws Exception {
        when(apiClient.getInstallation(777001L)).thenReturn(new GitHubAppInstallationInfo(
                777001L, "devpulse-org", "Organization", false, Map.of("metadata", "read")
        ));

        // 1. User mismatch rejected
        String stateA = initiateAndExtractState(adminUser, workspaceA, projectA1);
        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(maintainerUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "installationId": 777001, "setupAction": "install"}
                                """.formatted(stateA)))
                .andExpect(status().isBadRequest());

        // 2. Concurrent callbacks with the same state: only 1 succeeds
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    MvcResult res = mockMvc.perform(post("/api/v1/github/app/callback")
                                    .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("""
                                            {"state": "%s", "installationId": 777001, "setupAction": "install"}
                                            """.formatted(stateA)))
                            .andReturn();
                    return res.getResponse().getStatus();
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = List.of(futures.get(0).get(10, TimeUnit.SECONDS), futures.get(1).get(10, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(200, 400);
        } finally {
            pool.shutdownNow();
        }

        // 3. Replay of consumed state fails
        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "installationId": 777001, "setupAction": "install"}
                                """.formatted(stateA)))
                .andExpect(status().isBadRequest());

        // 4. Expired state fails
        String expiredRawState = "expired-state-value-123";
        installStateRepository.saveAndFlush(new GitHubAppInstallState(
                sha256Hex(expiredRawState),
                workspaceA,
                projectA1,
                adminUser,
                Instant.now().minusSeconds(60)
        ));
        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "installationId": 777001, "setupAction": "install"}
                                """.formatted(expiredRawState)))
                .andExpect(status().isBadRequest());

        // 5. Role downgrade between initiation and callback is rejected (403)
        String downgradedState = initiateAndExtractState(maintainerUser, workspaceA, projectA1);
        txTemplate.executeWithoutResult(status -> jdbcTemplate.update(
                "UPDATE workspace_members SET role = 'MEMBER' WHERE workspace_id = ? AND user_id = ?",
                workspaceA.getId(), maintainerUser.getId()
        ));
        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(maintainerUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "installationId": 777001, "setupAction": "install"}
                                """.formatted(downgradedState)))
                .andExpect(status().isForbidden());

        // 6. Suspended installation is rejected (409)
        String suspendedState = initiateAndExtractState(adminUser, workspaceA, projectA1);
        when(apiClient.getInstallation(777002L)).thenReturn(new GitHubAppInstallationInfo(
                777002L, "devpulse-org", "Organization", true, Map.of()
        ));
        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "installationId": 777002, "setupAction": "install"}
                                """.formatted(suspendedState)))
                .andExpect(status().isConflict());

        // 7. Workspace B cannot claim installation 777001 already owned by Workspace A (409)
        String conflictState = initiateAndExtractState(outsiderUser, workspaceB, projectB1);
        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(outsiderUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "installationId": 777001, "setupAction": "install"}
                                """.formatted(conflictState)))
                .andExpect(status().isConflict());
    }

    @Test
    void discoveryAndVerifiedConnectSupportMultipleProjectsAndPreserveManualConnections() throws Exception {
        installationRepository.saveAndFlush(new GitHubInstallation(
                workspaceA, 888001L, "devpulse-org", "Organization", GitHubInstallationStatus.ACTIVE, adminUser
        ));

        when(apiClient.createInstallationAccessToken(888001L))
                .thenReturn(new GitHubInstallationToken("fake-inst-token-never-exposed", Instant.now().plusSeconds(3600)));

        GitHubInstallationRepositorySummary repo1 = new GitHubInstallationRepositorySummary(
                1001L, "devpulse-org", "api-core", "devpulse-org/api-core",
                "https://github.com/devpulse-org/api-core", "main", true
        );
        GitHubInstallationRepositorySummary repo2 = new GitHubInstallationRepositorySummary(
                1002L, "devpulse-org", "web-ui", "devpulse-org/web-ui",
                "https://github.com/devpulse-org/web-ui", "main", false
        );
        when(apiClient.listInstallationRepositories(anyString(), anyInt(), anyInt()))
                .thenReturn(new GitHubInstallationRepositoryPage(2, 1, 100, false, List.of(repo1, repo2)));

        // MEMBER cannot discover repositories
        mockMvc.perform(get("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA1.getId() + "/github/app/repositories")
                        .with(jwt().jwt(j -> j.subject(memberUser.getId().toString()))))
                .andExpect(status().isForbidden());

        // ADMIN discovers repositories without token leakage
        MvcResult listRes = mockMvc.perform(get("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA1.getId() + "/github/app/repositories?page=1&per_page=10")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(2))
                .andExpect(jsonPath("$.items[0].fullName").value("devpulse-org/api-core"))
                .andReturn();
        assertThat(listRes.getResponse().getContentAsString()).doesNotContain("fake-inst-token-never-exposed");

        // Unaccessible repo ID (9999) is rejected
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA1.getId() + "/github/app/connect")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"githubRepositoryId": 9999}
                                """))
                .andExpect(status().isNotFound());

        // Connect repo1 to projectA1 via GITHUB_APP
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA1.getId() + "/github/app/connect")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"githubRepositoryId": 1001}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.connectionMode").value("GITHUB_APP"))
                .andExpect(jsonPath("$.installationId").value(888001))
                .andExpect(jsonPath("$.fullName").value("devpulse-org/api-core"));

        // Connect repo2 to projectA2 in the SAME workspace using the same installation
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA2.getId() + "/github/app/connect")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"githubRepositoryId": 1002}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.connectionMode").value("GITHUB_APP"));

        // Cross-workspace projectB1 cannot use workspaceA's installation
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceB.getId() + "/projects/" + projectB1.getId() + "/github/app/connect")
                        .with(jwt().jwt(j -> j.subject(outsiderUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"githubRepositoryId": 1001}
                                """))
                .andExpect(status().isConflict());

        // Existing manual connection still works on projectB1
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceB.getId() + "/projects/" + projectB1.getId() + "/github")
                        .with(jwt().jwt(j -> j.subject(outsiderUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "githubRepositoryId": 555001,
                                  "ownerLogin": "manual-org",
                                  "repositoryName": "legacy-repo",
                                  "htmlUrl": "https://github.com/manual-org/legacy-repo"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.connectionMode").value("MANUAL"));

        GitHubRepositoryConnection savedA1 = connectionRepository.findByProjectId(projectA1.getId()).orElseThrow();
        assertThat(savedA1.getConnectionMode()).isEqualTo(GitHubConnectionMode.GITHUB_APP);
        assertThat(savedA1.getAppInstallation()).isNotNull();
    }

    @Test
    void concurrentDifferentInstallationsOnSameWorkspaceAllowOnlyOneAndRepeatedSameInstallationUpdates() throws Exception {
        String state1 = initiateAndExtractState(adminUser, workspaceA, projectA1);
        String state2 = initiateAndExtractState(maintainerUser, workspaceA, projectA2);

        when(apiClient.getInstallation(900001L)).thenReturn(new GitHubAppInstallationInfo(
                900001L, "org-one", "Organization", false, Map.of()
        ));
        when(apiClient.getInstallation(900002L)).thenReturn(new GitHubAppInstallationInfo(
                900002L, "org-two", "Organization", false, Map.of()
        ));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return mockMvc.perform(post("/api/v1/github/app/callback")
                                .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"state": "%s", "installationId": 900001, "setupAction": "install"}
                                        """.formatted(state1)))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return mockMvc.perform(post("/api/v1/github/app/callback")
                                .with(jwt().jwt(j -> j.subject(maintainerUser.getId().toString())))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"state": "%s", "installationId": 900002, "setupAction": "install"}
                                        """.formatted(state2)))
                        .andReturn().getResponse().getStatus();
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }

        GitHubInstallation winner = installationRepository
                .findByWorkspaceIdAndStatusNot(workspaceA.getId(), GitHubInstallationStatus.DELETED)
                .orElseThrow();

        // Repeated callback for the SAME installation ID and SAME workspace updates cleanly
        String repeatState = initiateAndExtractState(adminUser, workspaceA, projectA1);
        when(apiClient.getInstallation(winner.getGithubInstallationId())).thenReturn(new GitHubAppInstallationInfo(
                winner.getGithubInstallationId(), "org-renamed", "Organization", false, Map.of()
        ));
        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "installationId": %d, "setupAction": "update"}
                                """.formatted(repeatState, winner.getGithubInstallationId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountLogin").value("org-renamed"));
    }

    @Test
    void callbackHandlesIdMismatchCancellationAndTransientFailureRetry() throws Exception {
        // 1. Response ID mismatch rejected without persisting installation
        String mismatchState = initiateAndExtractState(adminUser, workspaceA, projectA1);
        when(apiClient.getInstallation(910001L)).thenReturn(new GitHubAppInstallationInfo(
                999999L, "wrong-org", "Organization", false, Map.of()
        ));
        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "installationId": 910001, "setupAction": "install"}
                                """.formatted(mismatchState)))
                .andExpect(status().isBadRequest());
        assertThat(installationRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceA.getId())).isEmpty();

        // 2. Cancellation consumes state and creates no installation
        String cancelState = initiateAndExtractState(adminUser, workspaceA, projectA1);
        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "setupAction": "cancel"}
                                """.formatted(cancelState)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.setupAction").value("cancel"));
        assertThat(installationRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceA.getId())).isEmpty();

        // Replaying cancelled state fails
        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "setupAction": "cancel"}
                                """.formatted(cancelState)))
                .andExpect(status().isBadRequest());

        // 3. Transient GitHub API failure rolls back used_at so the same state can be retried
        String retryState = initiateAndExtractState(adminUser, workspaceA, projectA1);
        when(apiClient.getInstallation(910002L))
                .thenThrow(new com.devpulse.backend.github.exception.GitHubAppApiException(
                        com.devpulse.backend.github.exception.GitHubAppApiException.ErrorType.UPSTREAM_ERROR,
                        503,
                        "GitHub temporary error"
                ))
                .thenReturn(new GitHubAppInstallationInfo(
                        910002L, "recovered-org", "Organization", false, Map.of()
                ));

        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "installationId": 910002, "setupAction": "install"}
                                """.formatted(retryState)))
                .andExpect(status().isBadGateway());

        mockMvc.perform(post("/api/v1/github/app/callback")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"state": "%s", "installationId": 910002, "setupAction": "install"}
                                """.formatted(retryState)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountLogin").value("recovered-org"));
    }

    @Test
    void multiPageDiscoveryConnectsLaterPageAndConcurrentConnectsEnforceUniqueness() throws Exception {
        installationRepository.saveAndFlush(new GitHubInstallation(
                workspaceA, 920001L, "devpulse-org", "Organization", GitHubInstallationStatus.ACTIVE, adminUser
        ));
        when(apiClient.createInstallationAccessToken(920001L))
                .thenReturn(new GitHubInstallationToken("fake-tok", Instant.now().plusSeconds(3600)));

        GitHubInstallationRepositorySummary page1Repo = new GitHubInstallationRepositorySummary(
                2001L, "devpulse-org", "repo-1", "devpulse-org/repo-1",
                "https://github.com/devpulse-org/repo-1", "main", false
        );
        GitHubInstallationRepositorySummary page2Repo = new GitHubInstallationRepositorySummary(
                2002L, "devpulse-org", "repo-2", "devpulse-org/repo-2",
                "https://github.com/devpulse-org/repo-2", "main", true
        );
        when(apiClient.listInstallationRepositories("fake-tok", 1, 100))
                .thenReturn(new GitHubInstallationRepositoryPage(101, 1, 100, true, List.of(page1Repo)));
        when(apiClient.listInstallationRepositories("fake-tok", 2, 100))
                .thenReturn(new GitHubInstallationRepositoryPage(101, 2, 100, false, List.of(page2Repo)));

        // Discovery beyond 2,000-repository bound is rejected consistently
        mockMvc.perform(get("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA1.getId()
                        + "/github/app/repositories?page=21&per_page=100")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString()))))
                .andExpect(status().isBadRequest());

        // Page 2 discovery returns page2Repo
        mockMvc.perform(get("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA1.getId()
                        + "/github/app/repositories?page=2&per_page=100")
                        .with(jwt().jwt(j -> j.subject(adminUser.getId().toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].githubRepositoryId").value(2002));

        // Concurrent connect requests for the same repo across two projects in workspaceA: only 1 succeeds
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return mockMvc.perform(post("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA1.getId() + "/github/app/connect")
                                .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"githubRepositoryId": 2002}
                                        """))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return mockMvc.perform(post("/api/v1/workspaces/" + workspaceA.getId() + "/projects/" + projectA2.getId() + "/github/app/connect")
                                .with(jwt().jwt(j -> j.subject(adminUser.getId().toString())))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"githubRepositoryId": 2002}
                                        """))
                        .andReturn().getResponse().getStatus();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<Integer> statuses = List.of(f1.get(10, TimeUnit.SECONDS), f2.get(10, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        } finally {
            pool.shutdownNow();
        }
    }

    private String initiateAndExtractState(User actor, Workspace ws, Project proj) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/workspaces/" + ws.getId() + "/projects/" + proj.getId() + "/github/app/install-url")
                        .with(jwt().jwt(j -> j.subject(actor.getId().toString()))))
                .andExpect(status().isOk())
                .andReturn();
        Map<String, Object> body = jsonMapper.readValue(res.getResponse().getContentAsString(), new TypeReference<>() {});
        String installUrl = body.get("installUrl").toString();
        String query = URI.create(installUrl).getQuery();
        for (String param : query.split("&")) {
            if (param.startsWith("state=")) {
                return param.substring("state=".length());
            }
        }
        throw new IllegalStateException("Missing state in installUrl");
    }

    private static String sha256Hex(String value) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
