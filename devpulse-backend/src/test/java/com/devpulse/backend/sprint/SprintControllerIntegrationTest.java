package com.devpulse.backend.sprint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.entity.RefreshToken;
import com.devpulse.backend.auth.repository.RefreshTokenRepository;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.sprint.entity.Sprint;
import com.devpulse.backend.sprint.entity.SprintStatus;
import com.devpulse.backend.sprint.repository.SprintIssueRepository;
import com.devpulse.backend.sprint.repository.SprintRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("dev")
class SprintControllerIntegrationTest {

    private static final String ADMIN_EMAIL = "sprint.admin@devpulse.local";
    private static final String MAINTAINER_EMAIL = "sprint.maintainer@devpulse.local";
    private static final String MEMBER_EMAIL = "sprint.member@devpulse.local";
    private static final String OUTSIDER_EMAIL = "sprint.outsider@devpulse.local";
    private static final String PASSWORD = "StrongPassword123";

    private static final List<String> TEST_EMAILS = List.of(
            ADMIN_EMAIL,
            MAINTAINER_EMAIL,
            MEMBER_EMAIL,
            OUTSIDER_EMAIL
    );

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private SprintRepository sprintRepository;

    @Autowired
    private SprintIssueRepository sprintIssueRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        cleanupTestData();
    }

    @AfterEach
    void tearDown() {
        cleanupTestData();
    }

    private void cleanupTestData() {
        List<User> testUsers = TEST_EMAILS.stream()
                .map(userRepository::findByEmailIgnoreCase)
                .flatMap(java.util.Optional::stream)
                .toList();

        if (testUsers.isEmpty()) {
            return;
        }

        List<UUID> testUserIds = testUsers.stream().map(User::getId).toList();

        List<Workspace> ownedWorkspaces = workspaceRepository.findAll().stream()
                .filter(w -> testUserIds.contains(w.getCreatedBy().getId()))
                .toList();
        workspaceRepository.deleteAll(ownedWorkspaces);

        List<RefreshToken> tokens = refreshTokenRepository.findAll().stream()
                .filter(t -> testUserIds.contains(t.getUser().getId()))
                .toList();
        refreshTokenRepository.deleteAll(tokens);

        userRepository.deleteAll(testUsers);
    }

    @Test
    void sprintCreationPermissionsListingFilteringPaginationAndIdorPrevention() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String maintainerToken = registerAndGetToken("Maintainer User", MAINTAINER_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        UUID ws1 = createWorkspace(adminToken, "WS One");
        UUID ws2 = createWorkspace(outsiderToken, "WS Two");
        addMember(adminToken, ws1, MAINTAINER_EMAIL, "MAINTAINER");
        addMember(adminToken, ws1, MEMBER_EMAIL, "MEMBER");

        UUID p1 = createProject(adminToken, ws1, "Project One", "P1");
        UUID p2 = createProject(adminToken, ws1, "Project Two", "P2");
        UUID otherWsProject = createProject(outsiderToken, ws2, "Other Project", "OTH");

        // Invalid date range rejected -> 400
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/sprints")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Bad Dates",
                                  "startDate": "2026-12-20",
                                  "endDate": "2026-12-10"
                                }
                                """))
                .andExpect(status().isBadRequest());

        // MEMBER cannot create -> 403
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/sprints")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Member Sprint",
                                  "startDate": "2026-12-01",
                                  "endDate": "2026-12-14"
                                }
                                """))
                .andExpect(status().isForbidden());

        // ADMIN and MAINTAINER can create
        UUID sprint1 = createSprint(adminToken, ws1, p1, "Sprint 1", "2026-12-01", "2026-12-14");
        createSprint(maintainerToken, ws1, p1, "Sprint 2", "2026-12-15", "2026-12-28");
        UUID p2Sprint = createSprint(adminToken, ws1, p2, "P2 Sprint", "2026-12-01", "2026-12-14");
        UUID otherWsSprint = createSprint(outsiderToken, ws2, otherWsProject, "Other Sprint", "2026-12-01", "2026-12-14");

        // MEMBER can list with pagination and status filter
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/sprints?status=PLANNED&page=0&size=1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content[0].name").value("Sprint 2"));

        // Non-member cannot list or view -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/sprints")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        // Cross-project IDOR -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/sprints/" + p2Sprint)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        // Cross-workspace IDOR -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/sprints/" + otherWsSprint)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        // Valid detail retrieval
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/sprints/" + sprint1)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PLANNED"))
                .andExpect(jsonPath("$.issueCount").value(0));
    }

    @Test
    void sprintLifecycleConcurrentStartAndDeletionRules() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String maintainerToken = registerAndGetToken("Maintainer User", MAINTAINER_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);

        UUID ws = createWorkspace(adminToken, "WS Lifecycle");
        addMember(adminToken, ws, MAINTAINER_EMAIL, "MAINTAINER");
        addMember(adminToken, ws, MEMBER_EMAIL, "MEMBER");

        UUID p1 = createProject(adminToken, ws, "Project One", "P1");
        UUID sprintA = createSprint(adminToken, ws, p1, "Sprint A", "2026-12-01", "2026-12-14");
        UUID sprintB = createSprint(adminToken, ws, p1, "Sprint B", "2026-12-15", "2026-12-28");
        UUID issueId = createIssue(adminToken, ws, p1, "Sprint Task", "TASK", "MEDIUM");

        // Assign issue to Sprint A
        mockMvc.perform(post("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + sprintA + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken))
                .andExpect(status().isCreated());

        // MEMBER cannot start, update, complete, or delete -> 403
        mockMvc.perform(patch("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + sprintA + "/start")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isForbidden());

        // Concurrent start of Sprint A and Sprint B in same project -> exactly one 200, one 409
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        Callable<Integer> startSprintA = () -> {
            readyLatch.countDown();
            assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
            return mockMvc.perform(patch("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + sprintA + "/start")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andReturn().getResponse().getStatus();
        };
        Callable<Integer> startSprintB = () -> {
            readyLatch.countDown();
            assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
            return mockMvc.perform(patch("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + sprintB + "/start")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken))
                    .andReturn().getResponse().getStatus();
        };

        UUID activeSprintId;
        UUID plannedSprintId;
        try {
            Future<Integer> fA = executor.submit(startSprintA);
            Future<Integer> fB = executor.submit(startSprintB);
            assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();

            int statusA = fA.get(10, TimeUnit.SECONDS);
            int statusB = fB.get(10, TimeUnit.SECONDS);
            assertThat(List.of(statusA, statusB)).containsExactlyInAnyOrder(200, 409);

            activeSprintId = statusA == 200 ? sprintA : sprintB;
            plannedSprintId = statusA == 200 ? sprintB : sprintA;
        } finally {
            executor.shutdownNow();
        }

        // Cannot delete ACTIVE sprint -> 409
        mockMvc.perform(delete("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + activeSprintId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isConflict());

        // Cannot complete PLANNED sprint -> 409
        mockMvc.perform(patch("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + plannedSprintId + "/complete")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isConflict());

        // Complete ACTIVE sprint -> 200; issue status stays BACKLOG and association remains intact
        mockMvc.perform(patch("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + activeSprintId + "/complete")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        Issue persistedIssue = issueRepository.findById(issueId).orElseThrow();
        assertThat(persistedIssue.getStatus()).isEqualTo(IssueStatus.BACKLOG);

        // Cannot change dates of COMPLETED sprint -> 409
        mockMvc.perform(patch("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + activeSprintId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"startDate": "2026-12-02"}
                                """))
                .andExpect(status().isConflict());

        // Cannot delete COMPLETED sprint -> 409
        mockMvc.perform(delete("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + activeSprintId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isConflict());

        // Can delete PLANNED sprint even when it has issues; issues are NOT deleted
        UUID plannedIssue = createIssue(adminToken, ws, p1, "Planned Task", "TASK", "LOW");
        if (sprintIssueRepository.existsByIdIssueId(plannedIssue)) {
            throw new IllegalStateException("Unexpected assignment");
        }
        mockMvc.perform(post("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + plannedSprintId + "/issues/" + plannedIssue)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isCreated());

        mockMvc.perform(delete("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + plannedSprintId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(sprintRepository.findById(plannedSprintId)).isEmpty();
        assertThat(issueRepository.findById(plannedIssue)).isPresent();
    }

    @Test
    void issueAssignmentUniquenessCrossProjectRejectionConcurrencyAndRemoval() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);

        UUID ws = createWorkspace(adminToken, "WS Assignments");
        addMember(adminToken, ws, MEMBER_EMAIL, "MEMBER");

        UUID p1 = createProject(adminToken, ws, "Project One", "P1");
        UUID p2 = createProject(adminToken, ws, "Project Two", "P2");

        UUID sprint1 = createSprint(adminToken, ws, p1, "Sprint 1", "2026-12-01", "2026-12-14");
        UUID sprint2 = createSprint(adminToken, ws, p1, "Sprint 2", "2026-12-15", "2026-12-28");
        UUID p1Issue = createIssue(adminToken, ws, p1, "P1 Issue", "TASK", "HIGH");
        UUID p2Issue = createIssue(adminToken, ws, p2, "P2 Issue", "TASK", "HIGH");

        // Cross-project assignment rejected -> 404
        mockMvc.perform(post("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + sprint1 + "/issues/" + p2Issue)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        // MEMBER cannot assign -> 403
        mockMvc.perform(post("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + sprint1 + "/issues/" + p1Issue)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isForbidden());

        // Concurrent assignment of same issue to Sprint 1 and Sprint 2 -> exactly one 201, one 409
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        Callable<Integer> assignToSprint1 = () -> {
            readyLatch.countDown();
            assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
            return mockMvc.perform(post("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + sprint1 + "/issues/" + p1Issue)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andReturn().getResponse().getStatus();
        };
        Callable<Integer> assignToSprint2 = () -> {
            readyLatch.countDown();
            assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
            return mockMvc.perform(post("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + sprint2 + "/issues/" + p1Issue)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                    .andReturn().getResponse().getStatus();
        };

        UUID assignedSprintId;
        UUID otherSprintId;
        try {
            Future<Integer> f1 = executor.submit(assignToSprint1);
            Future<Integer> f2 = executor.submit(assignToSprint2);
            assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();

            int s1 = f1.get(10, TimeUnit.SECONDS);
            int s2 = f2.get(10, TimeUnit.SECONDS);
            assertThat(List.of(s1, s2)).containsExactlyInAnyOrder(201, 409);

            assignedSprintId = s1 == 201 ? sprint1 : sprint2;
            otherSprintId = s1 == 201 ? sprint2 : sprint1;
        } finally {
            executor.shutdownNow();
        }

        // Duplicate/second-sprint assignment rejected -> 409
        mockMvc.perform(post("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + otherSprintId + "/issues/" + p1Issue)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isConflict());

        // List sprint issues shows 1 issue
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + assignedSprintId + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(p1Issue.toString()));

        // Remove issue from sprint -> 204; issue still exists
        mockMvc.perform(delete("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/sprints/" + assignedSprintId + "/issues/" + p1Issue)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(issueRepository.findById(p1Issue)).isPresent();
        assertThat(sprintIssueRepository.existsByIdIssueId(p1Issue)).isFalse();
    }

    private String registerAndGetToken(String fullName, String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "%s",
                                  "email": "%s",
                                  "password": "%s"
                                }
                                """.formatted(fullName, email, PASSWORD)))
                .andExpect(status().isCreated())
                .andReturn();
        return extractJsonField(result.getResponse().getContentAsString(), "accessToken");
    }

    private UUID createWorkspace(String token, String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/workspaces")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "%s"}
                                """.formatted(name)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(extractJsonField(result.getResponse().getContentAsString(), "id"));
    }

    private void addMember(String adminToken, UUID workspaceId, String email, String role) throws Exception {
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "role": "%s"
                                }
                                """.formatted(email, role)))
                .andExpect(status().isCreated());
    }

    private UUID createProject(String token, UUID workspaceId, String name, String key) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "projectKey": "%s"
                                }
                                """.formatted(name, key)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(extractJsonField(result.getResponse().getContentAsString(), "id"));
    }

    private UUID createIssue(String token, UUID workspaceId, UUID projectId, String title, String type, String priority)
            throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "%s",
                                  "issueType": "%s",
                                  "priority": "%s"
                                }
                                """.formatted(title, type, priority)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(extractJsonField(result.getResponse().getContentAsString(), "id"));
    }

    private UUID createSprint(
            String token,
            UUID workspaceId,
            UUID projectId,
            String name,
            String startDate,
            String endDate
    ) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/sprints")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "startDate": "%s",
                                  "endDate": "%s"
                                }
                                """.formatted(name, startDate, endDate)))
                .andExpect(status().isCreated())
                .andReturn();
        return UUID.fromString(extractJsonField(result.getResponse().getContentAsString(), "id"));
    }

    private String extractJsonField(String json, String fieldName) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(fieldName) + "\":\"([^\"]+)\"").matcher(json);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
