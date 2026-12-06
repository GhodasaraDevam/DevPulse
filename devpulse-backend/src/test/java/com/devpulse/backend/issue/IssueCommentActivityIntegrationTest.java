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
import com.devpulse.backend.issue.activity.entity.IssueActivity;
import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.repository.IssueActivityRepository;
import com.devpulse.backend.issue.comment.repository.IssueCommentRepository;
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
class IssueCommentActivityIntegrationTest {

    private static final String ADMIN_EMAIL = "ca.admin@devpulse.local";
    private static final String MEMBER_EMAIL = "ca.member@devpulse.local";
    private static final String OUTSIDER_EMAIL = "ca.outsider@devpulse.local";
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
    private IssueCommentRepository commentRepository;

    @Autowired
    private IssueActivityRepository activityRepository;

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
    void commentCrudValidationAuthorOnlyOwnershipAndIdorPrevention() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        User member = userRepository.findByEmailIgnoreCase(MEMBER_EMAIL).orElseThrow();
        User outsider = userRepository.findByEmailIgnoreCase(OUTSIDER_EMAIL).orElseThrow();

        UUID ws1 = createWorkspace(adminToken, "Comment WS");
        UUID ws2 = createWorkspace(outsiderToken, "Other WS");
        addMember(adminToken, ws1, MEMBER_EMAIL, "MEMBER");

        UUID p1 = createProject(adminToken, ws1, "Project One", "P1");
        UUID p2 = createProject(adminToken, ws1, "Project Two", "P2");
        UUID otherWsProject = createProject(outsiderToken, ws2, "Other Project", "OTH");

        UUID issue1 = createIssue(adminToken, ws1, p1, "Issue One", "TASK", "MEDIUM");
        UUID p2Issue = createIssue(adminToken, ws1, p2, "P2 Issue", "TASK", "LOW");
        UUID otherWsIssue = createIssue(outsiderToken, ws2, otherWsProject, "Other WS Issue", "TASK", "LOW");

        // Reject blank content -> 400
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issue1 + "/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content": "   "}
                                """))
                .andExpect(status().isBadRequest());

        // Reject > 10000 characters -> 400
        String tooLong = "a".repeat(10001);
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issue1 + "/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content": "%s"}
                                """.formatted(tooLong)))
                .andExpect(status().isBadRequest());

        // Member creates comment; author comes from JWT, not forged authorId
        MvcResult c1Result = mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issue1 + "/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "content": "First comment",
                                  "authorId": "%s"
                                }
                                """.formatted(outsider.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.authorId").value(member.getId().toString()))
                .andExpect(jsonPath("$.content").value("First comment"))
                .andReturn();
        UUID comment1Id = UUID.fromString(extractJsonField(c1Result.getResponse().getContentAsString(), "id"));

        // Admin creates second comment
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issue1 + "/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content": "Second comment"}
                                """))
                .andExpect(status().isCreated());

        // List comments oldest first with pagination
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issue1 + "/comments?page=0&size=1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].content").value("First comment"));

        // ADMIN cannot update or delete MEMBER's comment -> 403
        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issue1 + "/comments/" + comment1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content": "Admin hijack"}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issue1 + "/comments/" + comment1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        // Non-member rejected -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issue1 + "/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        // Cross-project and cross-workspace comment IDOR -> 404
        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + p2Issue + "/comments/" + comment1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content": "Cross project"}
                                """))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + otherWsIssue + "/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        // Author updates own comment -> 200
        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issue1 + "/comments/" + comment1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content": "Edited first comment"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("Edited first comment"));

        // Author deletes own comment -> 204; COMMENT_DELETED activity remains without comment body
        mockMvc.perform(delete("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issue1 + "/comments/" + comment1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isNoContent());

        assertThat(commentRepository.findById(comment1Id)).isEmpty();
        List<IssueActivity> deletedActivities = activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(issue1)
                        && a.getActivityType() == IssueActivityType.COMMENT_DELETED)
                .toList();
        assertThat(deletedActivities).hasSize(1);
        assertThat(deletedActivities.get(0).getMetadata().toString()).doesNotContain("Edited first comment");
    }

    @Test
    void automaticActivityRecordingFilteringPaginationRollbackAndSecurity() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        User admin = userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).orElseThrow();
        User member = userRepository.findByEmailIgnoreCase(MEMBER_EMAIL).orElseThrow();

        UUID ws1 = createWorkspace(adminToken, "Activity WS");
        UUID ws2 = createWorkspace(outsiderToken, "Other WS");
        addMember(adminToken, ws1, MEMBER_EMAIL, "MEMBER");

        UUID p1 = createProject(adminToken, ws1, "Project One", "P1");
        UUID p2 = createProject(adminToken, ws1, "Project Two", "P2");
        UUID otherWsProject = createProject(outsiderToken, ws2, "Other Project", "OTH");

        UUID sprintId = createSprint(adminToken, ws1, p1, "Sprint 1", "2026-12-01", "2026-12-14");
        UUID issueId = createIssue(adminToken, ws1, p1, "Tracked Issue", "TASK", "MEDIUM");
        UUID p2Issue = createIssue(adminToken, ws1, p2, "P2 Issue", "TASK", "LOW");
        UUID otherWsIssue = createIssue(outsiderToken, ws2, otherWsProject, "Other WS Issue", "TASK", "LOW");

        // No-op update produces ZERO new activity entries
        long beforeNoOpCount = countActivitiesForIssue(issueId);
        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title": "Tracked Issue", "priority": "MEDIUM"}
                                """))
                .andExpect(status().isOk());
        assertThat(countActivitiesForIssue(issueId)).isEqualTo(beforeNoOpCount);

        // Multi-field update: priority, assignee, dueDate, title
        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "Tracked Issue Updated",
                                  "priority": "HIGH",
                                  "assigneeId": "%s",
                                  "dueDate": "2026-12-31"
                                }
                                """.formatted(member.getId())))
                .andExpect(status().isOk());

        // Failed transition does NOT record activity
        long beforeFailedTransition = countActivitiesForIssue(issueId);
        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "DONE"}
                                """))
                .andExpect(status().isConflict());
        assertThat(countActivitiesForIssue(issueId)).isEqualTo(beforeFailedTransition);

        // Valid status transition
        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "TODO"}
                                """))
                .andExpect(status().isOk());

        // Sprint assign & remove
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/sprints/" + sprintId + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isCreated());

        mockMvc.perform(delete("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/sprints/" + sprintId + "/issues/" + issueId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        // Comment add, update, delete
        MvcResult cRes = mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/comments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content": "Hello"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        UUID commentId = UUID.fromString(extractJsonField(cRes.getResponse().getContentAsString(), "id"));

        mockMvc.perform(patch("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/comments/" + commentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content": "Hello edited"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/comments/" + commentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isNoContent());

        // Verify all expected activity types were recorded in DB
        List<IssueActivityType> recordedTypes = activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(issueId))
                .map(IssueActivity::getActivityType)
                .toList();

        assertThat(recordedTypes).containsExactlyInAnyOrder(
                IssueActivityType.ISSUE_CREATED,
                IssueActivityType.ISSUE_UPDATED,
                IssueActivityType.PRIORITY_CHANGED,
                IssueActivityType.ASSIGNEE_CHANGED,
                IssueActivityType.DUE_DATE_CHANGED,
                IssueActivityType.STATUS_CHANGED,
                IssueActivityType.SPRINT_ASSIGNED,
                IssueActivityType.SPRINT_REMOVED,
                IssueActivityType.COMMENT_ADDED,
                IssueActivityType.COMMENT_UPDATED,
                IssueActivityType.COMMENT_DELETED
        );

        // Filter activities by activityType=STATUS_CHANGED
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/activities")
                        .param("activityType", "STATUS_CHANGED")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].metadata.from").value("BACKLOG"))
                .andExpect(jsonPath("$.content[0].metadata.to").value("TODO"));

        // Filter activities by actorId=admin and paginate
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/activities")
                        .param("actorId", admin.getId().toString())
                        .param("page", "0")
                        .param("size", "2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content.length()").value(2));

        // Non-member cannot read activities -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/activities")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        // Cross-project & cross-workspace activity access -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + p2Issue + "/activities")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + otherWsIssue + "/activities")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        // Activity endpoint is strictly read-only (POST/DELETE not allowed -> 405/403)
        mockMvc.perform(post("/api/v1/workspaces/" + ws1 + "/projects/" + p1 + "/issues/" + issueId + "/activities")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isMethodNotAllowed());
    }

    private long countActivitiesForIssue(UUID issueId) {
        return activityRepository.findAll().stream()
                .filter(a -> a.getIssue().getId().equals(issueId))
                .count();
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

    private String extractJsonField(String json, String fieldName) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(fieldName) + "\":\"([^\"]+)\"").matcher(json);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
