package com.devpulse.backend.issue;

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
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
class IssueControllerIntegrationTest {

    private static final String ADMIN_EMAIL = "issue.admin@devpulse.local";
    private static final String MAINTAINER_EMAIL = "issue.maintainer@devpulse.local";
    private static final String MEMBER_EMAIL = "issue.member@devpulse.local";
    private static final String OUTSIDER_EMAIL = "issue.outsider@devpulse.local";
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
    private ProjectRepository projectRepository;

    @Autowired
    private IssueRepository issueRepository;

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
    void issueCreationKeyGenerationValidationAndConcurrency() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String maintainerToken = registerAndGetToken("Maintainer User", MAINTAINER_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        User member = userRepository.findByEmailIgnoreCase(MEMBER_EMAIL).orElseThrow();
        User outsider = userRepository.findByEmailIgnoreCase(OUTSIDER_EMAIL).orElseThrow();

        UUID ws1 = createWorkspace(adminToken, "WS One");
        UUID ws2 = createWorkspace(outsiderToken, "WS Two");
        addMember(adminToken, ws1, MAINTAINER_EMAIL, "MAINTAINER");
        addMember(adminToken, ws1, MEMBER_EMAIL, "MEMBER");

        UUID project1 = createProject(adminToken, ws1, "DevPulse", "DP");
        UUID ws2LabelId = createLabel(outsiderToken, ws2, "OtherLabel", "#123456");

        // ADMIN, MAINTAINER, and MEMBER can create issues; reporter comes from JWT
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + project1 + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Fix login race",
                                  "description": "Details here",
                                  "issueType": "BUG",
                                  "priority": "HIGH",
                                  "assigneeId": "%s",
                                  "dueDate": "2026-12-31",
                                  "reporterId": "%s"
                                }
                                """.formatted(member.getId(), outsider.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.issueKey").value("DP-1"))
                .andExpect(jsonPath("$.status").value("BACKLOG"))
                .andExpect(jsonPath("$.reporterId").value(member.getId().toString()))
                .andExpect(jsonPath("$.assigneeId").value(member.getId().toString()));

        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + project1 + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Add metrics",
                                  "issueType": "FEATURE",
                                  "priority": "MEDIUM"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.issueKey").value("DP-2"));

        // Non-member cannot create -> 404
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + project1 + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Unauthorized",
                                  "issueType": "TASK",
                                  "priority": "LOW"
                                }
                                """))
                .andExpect(status().isNotFound());

        // Cross-workspace assignee rejected -> 400
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + project1 + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Bad assignee",
                                  "issueType": "TASK",
                                  "priority": "LOW",
                                  "assigneeId": "%s"
                                }
                                """.formatted(outsider.getId())))
                .andExpect(status().isBadRequest());

        // Cross-workspace label rejected -> 400
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + project1 + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Bad label",
                                  "issueType": "TASK",
                                  "priority": "LOW",
                                  "labelIds": ["%s"]
                                }
                                """.formatted(ws2LabelId)))
                .andExpect(status().isBadRequest());

        // Concurrent issue creation produces unique sequential keys
        int threadCount = 4;
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        Callable<String> createTask = () -> {
            readyLatch.countDown();
            assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
            MvcResult res = mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + project1 + "/issues")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "title": "Concurrent Issue",
                                      "issueType": "TASK",
                                      "priority": "MEDIUM"
                                    }
                                    """))
                    .andExpect(status().isCreated())
                    .andReturn();
            return extractJsonField(res.getResponse().getContentAsString(), "issueKey");
        };

        try {
            List<Future<String>> futures = List.of(
                    executor.submit(createTask),
                    executor.submit(createTask),
                    executor.submit(createTask),
                    executor.submit(createTask)
            );
            assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();

            Set<String> keys = new HashSet<>();
            for (Future<String> future : futures) {
                keys.add(future.get(10, TimeUnit.SECONDS));
            }
            assertThat(keys).hasSize(threadCount);
            assertThat(keys).containsExactlyInAnyOrder("DP-3", "DP-4", "DP-5", "DP-6");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void filteringSearchPaginationRetrievalAndIdorPrevention() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        User member = userRepository.findByEmailIgnoreCase(MEMBER_EMAIL).orElseThrow();
        UUID ws1 = createWorkspace(adminToken, "WS One");
        UUID ws2 = createWorkspace(outsiderToken, "WS Two");
        addMember(adminToken, ws1, MEMBER_EMAIL, "MEMBER");

        UUID p1 = createProject(adminToken, ws1, "Project One", "P1");
        UUID p2 = createProject(adminToken, ws1, "Project Two", "P2");
        UUID otherWsProject = createProject(outsiderToken, ws2, "Other Project", "OTH");

        UUID bugLabel = createLabel(adminToken, ws1, "Backend", "#FF0000");

        UUID issue1 = createIssue(adminToken, ws1, p1, "Auth bug", "BUG", "CRITICAL", member.getId(), List.of(bugLabel));
        createIssue(adminToken, ws1, p1, "UI polish", "TASK", "LOW", null, List.of());
        createIssue(adminToken, ws1, p1, "Search feature", "FEATURE", "HIGH", null, List.of());
        UUID p2Issue = createIssue(adminToken, ws1, p2, "P2 Issue", "TASK", "LOW", null, List.of());
        UUID otherWsIssue = createIssue(outsiderToken, ws2, otherWsProject, "Other WS Issue", "TASK", "LOW", null, List.of());

        // Filter by priority + labelId
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues")
                        .param("priority", "CRITICAL")
                        .param("labelId", bugLabel.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(issue1.toString()))
                .andExpect(jsonPath("$.content[0].labels[0].name").value("Backend"));

        // Search by issueKey
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues")
                        .param("search", "P1-2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].title").value("UI polish"));

        // Pagination
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues?page=0&size=2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2));

        // Non-member cannot list -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        // Cross-project issue UUID cannot bypass project check -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + p2Issue)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        // Cross-workspace issue UUID -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + otherWsIssue)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void statusTransitionsPartialUpdatesDeletionAndLabelManagement() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String maintainerToken = registerAndGetToken("Maintainer User", MAINTAINER_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        User admin = userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).orElseThrow();
        User outsider = userRepository.findByEmailIgnoreCase(OUTSIDER_EMAIL).orElseThrow();

        UUID ws1 = createWorkspace(adminToken, "WS One");
        UUID ws2 = createWorkspace(outsiderToken, "WS Two");
        addMember(adminToken, ws1, MAINTAINER_EMAIL, "MAINTAINER");
        addMember(adminToken, ws1, MEMBER_EMAIL, "MEMBER");

        UUID p1 = createProject(adminToken, ws1, "Project One", "P1");
        UUID label1 = createLabel(adminToken, ws1, "Urgent", "#FF5733");
        UUID ws2Label = createLabel(outsiderToken, ws2, "Foreign", "#000000");

        // Case-insensitive duplicate label rejected -> 409
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/labels")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "urgent", "color": "#111111"}
                                """))
                .andExpect(status().isConflict());

        // MEMBER cannot manage labels -> 403, can list -> 200
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/labels")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "MemberLabel"}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/labels")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        UUID issueId = createIssue(adminToken, ws1, p1, "Workflow Issue", "TASK", "MEDIUM", null, List.of(label1));

        // Partial update by member
        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Updated Workflow Issue",
                                  "priority": "HIGH",
                                  "reporterId": "%s",
                                  "issueKey": "HACK-99"
                                }
                                """.formatted(outsider.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Updated Workflow Issue"))
                .andExpect(jsonPath("$.priority").value("HIGH"))
                .andExpect(jsonPath("$.reporterId").value(admin.getId().toString()))
                .andExpect(jsonPath("$.issueKey").value("P1-1"));

        // Invalid label in update rejected -> 400
        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"labelIds": ["%s"]}
                                """.formatted(ws2Label)))
                .andExpect(status().isBadRequest());

        // Invalid transition BACKLOG -> DONE rejected -> 409
        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "DONE"}
                                """))
                .andExpect(status().isConflict());

        // Valid transition chain: BACKLOG -> TODO -> IN_PROGRESS -> IN_REVIEW -> DONE -> TODO -> CANCELLED -> TODO -> BACKLOG -> CANCELLED
        String[] validSequence = {"TODO", "IN_PROGRESS", "IN_REVIEW", "DONE", "TODO", "CANCELLED", "TODO", "BACKLOG", "CANCELLED"};
        for (String nextStatus : validSequence) {
            mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/status")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"status": "%s"}
                                    """.formatted(nextStatus)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value(nextStatus));
        }

        // Deleting label removes assignment without deleting issue
        mockMvc.perform(delete("/api/v1/workspaces/" + ws1 + "/labels/" + label1)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.labels.length()").value(0));

        // MEMBER cannot delete issue -> 403
        mockMvc.perform(delete("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isForbidden());

        // MAINTAINER can delete issue -> 204; workspace & project remain intact
        mockMvc.perform(delete("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken))
                .andExpect(status().isNoContent());

        assertThat(issueRepository.findById(issueId)).isEmpty();
        assertThat(projectRepository.findById(p1)).isPresent();
        assertThat(workspaceRepository.findById(ws1)).isPresent();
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
