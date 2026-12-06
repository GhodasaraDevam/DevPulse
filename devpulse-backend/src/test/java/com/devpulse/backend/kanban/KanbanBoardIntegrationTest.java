package com.devpulse.backend.kanban;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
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
import com.devpulse.backend.sprint.repository.SprintIssueRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.util.List;
import java.util.UUID;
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
class KanbanBoardIntegrationTest {

    private static final String ADMIN_EMAIL = "kanban.admin@devpulse.local";
    private static final String MEMBER_EMAIL = "kanban.member@devpulse.local";
    private static final String OUTSIDER_EMAIL = "kanban.outsider@devpulse.local";
    private static final String PASSWORD = "StrongPassword123";

    private static final List<String> TEST_EMAILS = List.of(
            ADMIN_EMAIL,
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
    void boardRetrievalColumnOrderingEmptyProjectAndAccessControl() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        UUID ws1 = createWorkspace(adminToken, "Kanban WS");
        UUID ws2 = createWorkspace(outsiderToken, "Other WS");
        addMember(adminToken, ws1, MEMBER_EMAIL, "MEMBER");

        UUID p1 = createProject(adminToken, ws1, "Kanban Project", "KB");
        UUID emptyProject = createProject(adminToken, ws1, "Empty Project", "EMP");
        UUID otherWsProject = createProject(outsiderToken, ws2, "Other Project", "OTH");

        // Empty project returns 6 empty columns in exact order
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + emptyProject + "/board")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIssues").value(0))
                .andExpect(jsonPath("$.columns.length()").value(6))
                .andExpect(jsonPath("$.columns[0].status").value("BACKLOG"))
                .andExpect(jsonPath("$.columns[1].status").value("TODO"))
                .andExpect(jsonPath("$.columns[2].status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.columns[3].status").value("IN_REVIEW"))
                .andExpect(jsonPath("$.columns[4].status").value("DONE"))
                .andExpect(jsonPath("$.columns[5].status").value("CANCELLED"));

        // Create issues across all 6 statuses
        UUID iBacklog = createIssue(adminToken, ws1, p1, "Backlog Task", "TASK", "LOW", null, List.of());
        UUID iTodo = createIssue(adminToken, ws1, p1, "Todo Task", "TASK", "MEDIUM", null, List.of());
        UUID iInProgress = createIssue(adminToken, ws1, p1, "InProgress Bug", "BUG", "HIGH", null, List.of());
        UUID iInReview = createIssue(adminToken, ws1, p1, "InReview Feature", "FEATURE", "CRITICAL", null, List.of());
        UUID iDone = createIssue(adminToken, ws1, p1, "Done Task", "TASK", "HIGH", null, List.of());
        UUID iCancelled = createIssue(adminToken, ws1, p1, "Cancelled Task", "TASK", "LOW", null, List.of());

        transition(adminToken, ws1, p1, iTodo, "TODO");
        transition(adminToken, ws1, p1, iInProgress, "TODO", "IN_PROGRESS");
        transition(adminToken, ws1, p1, iInReview, "TODO", "IN_PROGRESS", "IN_REVIEW");
        transition(adminToken, ws1, p1, iDone, "TODO", "IN_PROGRESS", "IN_REVIEW", "DONE");
        transition(adminToken, ws1, p1, iCancelled, "CANCELLED");

        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/board")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIssues").value(6))
                .andExpect(jsonPath("$.columns[0].totalIssues").value(1))
                .andExpect(jsonPath("$.columns[0].issues[0].id").value(iBacklog.toString()))
                .andExpect(jsonPath("$.columns[1].totalIssues").value(1))
                .andExpect(jsonPath("$.columns[1].issues[0].id").value(iTodo.toString()))
                .andExpect(jsonPath("$.columns[2].totalIssues").value(1))
                .andExpect(jsonPath("$.columns[2].issues[0].id").value(iInProgress.toString()))
                .andExpect(jsonPath("$.columns[3].totalIssues").value(1))
                .andExpect(jsonPath("$.columns[3].issues[0].id").value(iInReview.toString()))
                .andExpect(jsonPath("$.columns[4].totalIssues").value(1))
                .andExpect(jsonPath("$.columns[4].issues[0].id").value(iDone.toString()))
                .andExpect(jsonPath("$.columns[5].totalIssues").value(1))
                .andExpect(jsonPath("$.columns[5].issues[0].id").value(iCancelled.toString()));

        // Non-member -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/board")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        // Cross-workspace project IDOR -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + otherWsProject + "/board")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void boardFilteringSearchAndIndependentColumnPagination() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);

        User admin = userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).orElseThrow();
        User member = userRepository.findByEmailIgnoreCase(MEMBER_EMAIL).orElseThrow();

        UUID ws = createWorkspace(adminToken, "Filter WS");
        addMember(adminToken, ws, MEMBER_EMAIL, "MEMBER");
        UUID p1 = createProject(adminToken, ws, "Filter Project", "FLT");

        UUID backendLabel = createLabel(adminToken, ws, "Backend", "#112233");
        UUID sprintId = createSprint(adminToken, ws, p1, "Sprint 1", "2026-12-01", "2026-12-14");

        // 3 BACKLOG issues and 1 TODO issue
        UUID b1 = createIssue(adminToken, ws, p1, "Auth API", "BUG", "HIGH", member.getId(), List.of(backendLabel));
        createIssue(memberToken, ws, p1, "Metrics API", "FEATURE", "LOW", admin.getId(), List.of());
        createIssue(adminToken, ws, p1, "Docs update", "TASK", "HIGH", null, List.of());
        UUID t1 = createIssue(adminToken, ws, p1, "Todo Auth", "BUG", "HIGH", member.getId(), List.of(backendLabel));
        transition(adminToken, ws, p1, t1, "TODO");

        assignIssueToSprint(adminToken, ws, p1, sprintId, b1);

        // Filter by priority=HIGH
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/board")
                        .param("priority", "HIGH")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIssues").value(3))
                .andExpect(jsonPath("$.columns[0].totalIssues").value(2))
                .andExpect(jsonPath("$.columns[1].totalIssues").value(1));

        // Filter by assigneeId
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/board")
                        .param("assigneeId", member.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIssues").value(2));

        // Filter by issueType=FEATURE
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/board")
                        .param("issueType", "FEATURE")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIssues").value(1))
                .andExpect(jsonPath("$.columns[0].issues[0].title").value("Metrics API"));

        // Filter by reporterId=member
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/board")
                        .param("reporterId", member.getId().toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIssues").value(1))
                .andExpect(jsonPath("$.columns[0].issues[0].title").value("Metrics API"));

        // Filter by labelId
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/board")
                        .param("labelId", backendLabel.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIssues").value(2));

        // Filter by sprintId
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/board")
                        .param("sprintId", sprintId.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIssues").value(1))
                .andExpect(jsonPath("$.columns[0].issues[0].id").value(b1.toString()));

        // Search by title and issueKey
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/board")
                        .param("search", "FLT-1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIssues").value(1))
                .andExpect(jsonPath("$.columns[0].issues[0].issueKey").value("FLT-1"));

        // Independent pagination across columns (size=1 -> BACKLOG has 3 total, 1 returned; TODO has 1 total, 1 returned)
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/board?page=0&size=1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalIssues").value(4))
                .andExpect(jsonPath("$.columns[0].totalIssues").value(3))
                .andExpect(jsonPath("$.columns[0].issues.length()").value(1))
                .andExpect(jsonPath("$.columns[0].totalPages").value(3))
                .andExpect(jsonPath("$.columns[0].last").value(false))
                .andExpect(jsonPath("$.columns[1].totalIssues").value(1))
                .andExpect(jsonPath("$.columns[1].issues.length()").value(1))
                .andExpect(jsonPath("$.columns[1].last").value(true));

        // Max page size clamped to 100
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/board?page=0&size=500")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[0].size").value(100));
    }

    @Test
    void issueMovementBetweenColumnsPreservesMetadataAndRejectsInvalidTransitions() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        User admin = userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).orElseThrow();
        User member = userRepository.findByEmailIgnoreCase(MEMBER_EMAIL).orElseThrow();

        UUID ws = createWorkspace(adminToken, "Move WS");
        addMember(adminToken, ws, MEMBER_EMAIL, "MEMBER");
        UUID p1 = createProject(adminToken, ws, "Move Project", "MV");
        UUID labelId = createLabel(adminToken, ws, "Priority", "#ABCDEF");
        UUID sprintId = createSprint(adminToken, ws, p1, "Sprint 1", "2026-12-01", "2026-12-14");

        UUID issueId = createIssue(adminToken, ws, p1, "Movable Issue", "TASK", "HIGH", member.getId(), List.of(labelId));
        assignIssueToSprint(adminToken, ws, p1, sprintId, issueId);

        // Invalid transition BACKLOG -> DONE returns 409 Conflict
        mockMvc.perform(patch("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/issues/" + issueId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "DONE"}
                                """))
                .andExpect(status().isConflict());

        // Member moves issue BACKLOG -> TODO via existing status endpoint
        mockMvc.perform(patch("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/issues/" + issueId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "TODO"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TODO"));

        // Verify DB state and preserved metadata (reporter, assignee, sprint, labels)
        Issue updated = issueRepository.findById(issueId).orElseThrow();
        assertThat(updated.getStatus()).isEqualTo(IssueStatus.TODO);
        assertThat(updated.getReporter().getId()).isEqualTo(admin.getId());
        assertThat(updated.getAssignee().getId()).isEqualTo(member.getId());
        assertThat(sprintIssueRepository.findByIdSprintIdAndIdIssueId(sprintId, issueId)).isPresent();

        // Board now shows the issue in TODO column and not in BACKLOG
        mockMvc.perform(get("/api/v1/workspaces/" + ws + "/projects/" + p1 + "/board")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.columns[0].totalIssues").value(0))
                .andExpect(jsonPath("$.columns[1].totalIssues").value(1))
                .andExpect(jsonPath("$.columns[1].issues[0].id").value(issueId.toString()))
                .andExpect(jsonPath("$.columns[1].issues[0].labels[0].id").value(labelId.toString()));
    }

    private void transition(String token, UUID ws, UUID projectId, UUID issueId, String... statuses) throws Exception {
        for (String status : statuses) {
            mockMvc.perform(patch("/api/v1/workspaces/" + ws + "/projects/" + projectId + "/issues/" + issueId + "/status")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"status": "%s"}
                                    """.formatted(status)))
                    .andExpect(status().isOk());
        }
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

    private UUID createLabel(String token, UUID workspaceId, String name, String color) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/labels")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "%s", "color": "%s"}
                                """.formatted(name, color)))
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

    private void assignIssueToSprint(String token, UUID ws, UUID projectId, UUID sprintId, UUID issueId)
            throws Exception {
        mockMvc.perform(post("/api/v1/workspaces/" + ws + "/projects/" + projectId + "/sprints/" + sprintId + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isCreated());
    }

    private UUID createIssue(
            String token,
            UUID workspaceId,
            UUID projectId,
            String title,
            String type,
            String priority,
            UUID assigneeId,
            List<UUID> labelIds
    ) throws Exception {
        String assigneePart = assigneeId == null ? "" : ", \"assigneeId\": \"" + assigneeId + "\"";
        String labelsPart = labelIds.isEmpty()
                ? ""
                : ", \"labelIds\": [" + labelIds.stream().map(id -> "\"" + id + "\"").reduce((a, b) -> a + "," + b).orElse("") + "]";

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/projects/" + projectId + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "%s",
                                  "issueType": "%s",
                                  "priority": "%s"%s%s
                                }
                                """.formatted(title, type, priority, assigneePart, labelsPart)))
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
