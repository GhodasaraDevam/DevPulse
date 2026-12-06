package com.devpulse.backend.project;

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
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.time.Instant;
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
class ProjectControllerIntegrationTest {

    private static final String ADMIN_EMAIL = "proj.admin@devpulse.local";
    private static final String MAINTAINER_EMAIL = "proj.maintainer@devpulse.local";
    private static final String MEMBER_EMAIL = "proj.member@devpulse.local";
    private static final String OUTSIDER_EMAIL = "proj.outsider@devpulse.local";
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
    void createProjectEnforcesPermissionsKeyNormalizationAndWorkspaceScopedUniqueness() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String maintainerToken = registerAndGetToken("Maintainer User", MAINTAINER_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        User admin = userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).orElseThrow();
        User outsider = userRepository.findByEmailIgnoreCase(OUTSIDER_EMAIL).orElseThrow();

        UUID workspace1 = createWorkspace(adminToken, "Workspace One");
        UUID workspace2 = createWorkspace(outsiderToken, "Workspace Two");
        addMember(adminToken, workspace1, MAINTAINER_EMAIL, "MAINTAINER");
        addMember(adminToken, workspace1, MEMBER_EMAIL, "MEMBER");

        // Unauthenticated rejected
        mockMvc.perform(post("/api/v1/workspaces/" + workspace1 + "/projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "API Gateway",
                                  "projectKey": "api-1"
                                }
                                """))
                .andExpect(status().isUnauthorized());

        // ADMIN creates project with lowercase key and forged createdBy -> normalized to uppercase, creator from JWT
        MvcResult created = mockMvc.perform(post("/api/v1/workspaces/" + workspace1 + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "API Gateway",
                                  "projectKey": "api-1",
                                  "description": "Core gateway",
                                  "createdBy": "%s"
                                }
                                """.formatted(outsider.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.projectKey").value("API-1"))
                .andExpect(jsonPath("$.status").value("PLANNED"))
                .andExpect(jsonPath("$.workspaceId").value(workspace1.toString()))
                .andExpect(jsonPath("$.createdBy").value(admin.getId().toString()))
                .andReturn();

        UUID projectId = UUID.fromString(extractJsonField(created.getResponse().getContentAsString(), "id"));
        Project saved = projectRepository.findById(projectId).orElseThrow();
        assertThat(saved.getCreatedBy().getId()).isEqualTo(admin.getId());

        // MAINTAINER can create project
        mockMvc.perform(post("/api/v1/workspaces/" + workspace1 + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Billing Service",
                                  "projectKey": "bill-1"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.projectKey").value("BILL-1"));

        // Duplicate key in same workspace -> 409 Conflict
        mockMvc.perform(post("/api/v1/workspaces/" + workspace1 + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Duplicate Key",
                                  "projectKey": "API-1"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("conflict"));

        // Invalid key characters -> 400 Bad Request
        mockMvc.perform(post("/api/v1/workspaces/" + workspace1 + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Bad Key",
                                  "projectKey": "api_1"
                                }
                                """))
                .andExpect(status().isBadRequest());

        // Same key in different workspace is allowed
        mockMvc.perform(post("/api/v1/workspaces/" + workspace2 + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Other API Gateway",
                                  "projectKey": "api-1"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.projectKey").value("API-1"));

        // MEMBER cannot create -> 403 Forbidden
        mockMvc.perform(post("/api/v1/workspaces/" + workspace1 + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Member Attempt",
                                  "projectKey": "mem-1"
                                }
                                """))
                .andExpect(status().isForbidden());

        // Non-member cannot create -> 404 Not Found
        mockMvc.perform(post("/api/v1/workspaces/" + workspace1 + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Outsider Attempt",
                                  "projectKey": "out-1"
                                }
                                """))
                .andExpect(status().isNotFound());
    }

    @Test
    void listAndRetrieveProjectsSupportPaginationAndPreventCrossWorkspaceIdor() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        UUID workspace1 = createWorkspace(adminToken, "Workspace One");
        UUID workspace2 = createWorkspace(outsiderToken, "Workspace Two");
        addMember(adminToken, workspace1, MEMBER_EMAIL, "MEMBER");

        createProject(adminToken, workspace1, "Project A", "PRJ-A");
        createProject(adminToken, workspace1, "Project B", "PRJ-B");
        createProject(adminToken, workspace1, "Project C", "PRJ-C");
        UUID otherProjectId = createProject(outsiderToken, workspace2, "Other Project", "OTH-1");

        // MEMBER can list with pagination
        mockMvc.perform(get("/api/v1/workspaces/" + workspace1 + "/projects?page=0&size=2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.first").value(true))
                .andExpect(jsonPath("$.last").value(false));

        // Non-member cannot list -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + workspace1 + "/projects")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        // Member can retrieve project in own workspace
        UUID projectAId = projectRepository.findByWorkspaceId(workspace1).stream()
                .filter(p -> "PRJ-A".equals(p.getProjectKey()))
                .findFirst().orElseThrow().getId();

        mockMvc.perform(get("/api/v1/workspaces/" + workspace1 + "/projects/" + projectAId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectKey").value("PRJ-A"));

        // Cross-workspace retrieval by guessing projectId from workspace2 under workspace1 -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + workspace1 + "/projects/" + otherProjectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        // Missing project -> 404
        mockMvc.perform(get("/api/v1/workspaces/" + workspace1 + "/projects/" + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateStatusAndDeleteEnforceRbacImmutabilityAndWorkspaceIsolation() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String maintainerToken = registerAndGetToken("Maintainer User", MAINTAINER_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        UUID workspace1 = createWorkspace(adminToken, "Workspace One");
        UUID workspace2 = createWorkspace(outsiderToken, "Workspace Two");
        addMember(adminToken, workspace1, MAINTAINER_EMAIL, "MAINTAINER");
        addMember(adminToken, workspace1, MEMBER_EMAIL, "MEMBER");

        UUID projectId = createProject(adminToken, workspace1, "Core Service", "CORE-1");
        UUID otherProjectId = createProject(outsiderToken, workspace2, "Other Service", "OTH-1");
        Instant initialUpdatedAt = projectRepository.findById(projectId).orElseThrow().getUpdatedAt();

        // MEMBER cannot update, change status, or delete -> 403
        mockMvc.perform(patch("/api/v1/workspaces/" + workspace1 + "/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Blocked"}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/v1/workspaces/" + workspace1 + "/projects/" + projectId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "ACTIVE"}
                                """))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/workspaces/" + workspace1 + "/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isForbidden());

        // MAINTAINER can update name/description without altering workspaceId or projectKey
        mockMvc.perform(patch("/api/v1/workspaces/" + workspace1 + "/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Core Service v2",
                                  "description": "Updated description",
                                  "projectKey": "HACKED",
                                  "workspaceId": "%s"
                                }
                                """.formatted(workspace2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Core Service v2"))
                .andExpect(jsonPath("$.description").value("Updated description"))
                .andExpect(jsonPath("$.projectKey").value("CORE-1"))
                .andExpect(jsonPath("$.workspaceId").value(workspace1.toString()));

        Instant refreshedUpdatedAt = projectRepository.findById(projectId).orElseThrow().getUpdatedAt();
        assertThat(refreshedUpdatedAt).isAfterOrEqualTo(initialUpdatedAt);

        // Invalid status rejected -> 400
        mockMvc.perform(patch("/api/v1/workspaces/" + workspace1 + "/projects/" + projectId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "INVALID_STATUS"}
                                """))
                .andExpect(status().isBadRequest());

        // MAINTAINER & ADMIN can change status (including repeated assignment)
        mockMvc.perform(patch("/api/v1/workspaces/" + workspace1 + "/projects/" + projectId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "ACTIVE"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        mockMvc.perform(patch("/api/v1/workspaces/" + workspace1 + "/projects/" + projectId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "ARCHIVED"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"));

        // Cross-workspace deletion rejected -> 404
        mockMvc.perform(delete("/api/v1/workspaces/" + workspace1 + "/projects/" + otherProjectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        assertThat(projectRepository.findById(otherProjectId)).isPresent();

        // MAINTAINER can delete project without affecting workspace or users
        mockMvc.perform(delete("/api/v1/workspaces/" + workspace1 + "/projects/" + projectId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + maintainerToken))
                .andExpect(status().isNoContent());

        assertThat(projectRepository.findById(projectId)).isEmpty();
        assertThat(workspaceRepository.findById(workspace1)).isPresent();
        assertThat(userRepository.findByEmailIgnoreCase(ADMIN_EMAIL)).isPresent();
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

    private String extractJsonField(String json, String fieldName) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(fieldName) + "\":\"([^\"]+)\"").matcher(json);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
