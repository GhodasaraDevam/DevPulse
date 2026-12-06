package com.devpulse.backend.workspace;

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
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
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
class WorkspaceControllerIntegrationTest {

    private static final String ADMIN_EMAIL = "ws.admin@devpulse.local";
    private static final String MAINTAINER_EMAIL = "ws.maintainer@devpulse.local";
    private static final String MEMBER_EMAIL = "ws.member@devpulse.local";
    private static final String OUTSIDER_EMAIL = "ws.outsider@devpulse.local";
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
    private WorkspaceMemberRepository workspaceMemberRepository;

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
    void createWorkspacePersistsAdminMembershipIgnoresForgedCreatorAndHandlesSlugCollisions() throws Exception {
        // Unauthenticated creation rejected
        mockMvc.perform(post("/api/v1/workspaces")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Core Platform"
                                }
                                """))
                .andExpect(status().isUnauthorized());

        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);
        User admin = userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).orElseThrow();
        User outsider = userRepository.findByEmailIgnoreCase(OUTSIDER_EMAIL).orElseThrow();

        // Attempt to supply forged createdBy in payload; must use JWT principal
        MvcResult first = mockMvc.perform(post("/api/v1/workspaces")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Core Platform",
                                  "description": "Engineering core",
                                  "createdBy": "%s"
                                }
                                """.formatted(outsider.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Core Platform"))
                .andExpect(jsonPath("$.slug").value("core-platform"))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andReturn();

        UUID workspaceId = UUID.fromString(extractJsonField(first.getResponse().getContentAsString(), "id"));
        Workspace savedWorkspace = workspaceRepository.findById(workspaceId).orElseThrow();
        assertThat(savedWorkspace.getCreatedBy().getId()).isEqualTo(admin.getId());

        WorkspaceMember creatorMember = workspaceMemberRepository
                .findByIdWorkspaceIdAndIdUserId(workspaceId, admin.getId())
                .orElseThrow();
        assertThat(creatorMember.getRole()).isEqualTo(WorkspaceRole.ADMIN);

        // Concurrent creation with identical name resolves slug collisions safely
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        Callable<Integer> createTask = () -> {
            readyLatch.countDown();
            assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
            MvcResult res = mockMvc.perform(post("/api/v1/workspaces")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "name": "Core Platform"
                                    }
                                    """))
                    .andReturn();
            return res.getResponse().getStatus();
        };

        try {
            Future<Integer> f1 = executor.submit(createTask);
            Future<Integer> f2 = executor.submit(createTask);
            assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();
            assertThat(f1.get(10, TimeUnit.SECONDS)).isEqualTo(201);
            assertThat(f2.get(10, TimeUnit.SECONDS)).isEqualTo(201);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void workspaceAccessIsolationPreventsIdorAndLeakingExistence() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        UUID adminWorkspaceId = createWorkspace(adminToken, "Alpha Team", "Alpha desc");
        createWorkspace(outsiderToken, "Beta Team", "Beta desc");

        // Admin only sees Alpha Team
        mockMvc.perform(get("/api/v1/workspaces")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(adminWorkspaceId.toString()))
                .andExpect(jsonPath("$[0].role").value("ADMIN"));

        // Outsider cannot view Alpha Team details or members (consistent 404)
        mockMvc.perform(get("/api/v1/workspaces/" + adminWorkspaceId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("not_found"));

        mockMvc.perform(get("/api/v1/workspaces/" + adminWorkspaceId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("not_found"));

        // Random nonexistent UUID also returns 404
        mockMvc.perform(get("/api/v1/workspaces/" + UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void rbacEnforcesAdminOnlyMutationsWhileMaintainerAndMemberCanRead() throws Exception {
        String adminToken = registerAndGetToken("Admin User", ADMIN_EMAIL);
        String maintainerToken = registerAndGetToken("Maintainer User", MAINTAINER_EMAIL);
        String memberToken = registerAndGetToken("Member User", MEMBER_EMAIL);
        String outsiderToken = registerAndGetToken("Outsider User", OUTSIDER_EMAIL);

        UUID workspaceId = createWorkspace(adminToken, "RBAC Workspace", "Initial");

        addMember(adminToken, workspaceId, MAINTAINER_EMAIL, "MAINTAINER");
        addMember(adminToken, workspaceId, MEMBER_EMAIL, "MEMBER");

        User memberUser = userRepository.findByEmailIgnoreCase(MEMBER_EMAIL).orElseThrow();

        // MAINTAINER and MEMBER can read workspace and members
        for (String token : List.of(maintainerToken, memberToken)) {
            mockMvc.perform(get("/api/v1/workspaces/" + workspaceId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/v1/workspaces/" + workspaceId + "/members")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(3))
                    .andExpect(jsonPath("$[0].passwordHash").doesNotExist());

            // Cannot update workspace
            mockMvc.perform(patch("/api/v1/workspaces/" + workspaceId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "name": "Hijacked"
                                    }
                                    """))
                    .andExpect(status().isForbidden());

            // Cannot add members
            mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/members")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "email": "%s",
                                      "role": "MEMBER"
                                    }
                                    """.formatted(OUTSIDER_EMAIL)))
                    .andExpect(status().isForbidden());

            // Cannot promote self or others
            mockMvc.perform(patch("/api/v1/workspaces/" + workspaceId + "/members/" + memberUser.getId() + "/role")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "role": "ADMIN"
                                    }
                                    """))
                    .andExpect(status().isForbidden());

            // Cannot remove members
            mockMvc.perform(delete("/api/v1/workspaces/" + workspaceId + "/members/" + memberUser.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());

            // Cannot delete workspace
            mockMvc.perform(delete("/api/v1/workspaces/" + workspaceId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());
        }

        // Outsider cannot delete workspace (404)
        mockMvc.perform(delete("/api/v1/workspaces/" + workspaceId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        // ADMIN can update workspace
        mockMvc.perform(patch("/api/v1/workspaces/" + workspaceId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Renamed Workspace",
                                  "description": "Updated desc"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed Workspace"))
                .andExpect(jsonPath("$.slug").value("renamed-workspace"))
                .andExpect(jsonPath("$.description").value("Updated desc"));

        // ADMIN can delete workspace without deleting member user accounts
        mockMvc.perform(delete("/api/v1/workspaces/" + workspaceId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(workspaceRepository.findById(workspaceId)).isEmpty();
        assertThat(userRepository.findByEmailIgnoreCase(MEMBER_EMAIL)).isPresent();
    }

    @Test
    void membershipValidationAndFinalAdminProtectionWorkUnderConcurrency() throws Exception {
        String adminToken = registerAndGetToken("Admin One", ADMIN_EMAIL);
        registerAndGetToken("Admin Two", MAINTAINER_EMAIL);

        User admin1 = userRepository.findByEmailIgnoreCase(ADMIN_EMAIL).orElseThrow();
        User admin2 = userRepository.findByEmailIgnoreCase(MAINTAINER_EMAIL).orElseThrow();

        UUID workspaceId = createWorkspace(adminToken, "Integrity Workspace", null);

        // Unknown email rejected
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "nobody@devpulse.local",
                                  "role": "MEMBER"
                                }
                                """))
                .andExpect(status().isNotFound());

        // Invalid role rejected
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "role": "SUPERADMIN"
                                }
                                """.formatted(MAINTAINER_EMAIL)))
                .andExpect(status().isBadRequest());

        // Duplicate membership rejected
        mockMvc.perform(post("/api/v1/workspaces/" + workspaceId + "/members")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "role": "ADMIN"
                                }
                                """.formatted(ADMIN_EMAIL)))
                .andExpect(status().isConflict());

        // Single final ADMIN cannot be demoted or removed
        mockMvc.perform(patch("/api/v1/workspaces/" + workspaceId + "/members/" + admin1.getId() + "/role")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "role": "MEMBER"
                                }
                                """))
                .andExpect(status().isConflict());

        mockMvc.perform(delete("/api/v1/workspaces/" + workspaceId + "/members/" + admin1.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isConflict());

        // Add second ADMIN, then attempt concurrent demotion of both ADMINs
        addMember(adminToken, workspaceId, MAINTAINER_EMAIL, "ADMIN");

        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        Callable<Integer> demoteAdmin1 = () -> {
            readyLatch.countDown();
            assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
            return mockMvc.perform(patch("/api/v1/workspaces/" + workspaceId + "/members/" + admin1.getId() + "/role")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "role": "MEMBER"
                                    }
                                    """))
                    .andReturn().getResponse().getStatus();
        };

        Callable<Integer> demoteAdmin2 = () -> {
            readyLatch.countDown();
            assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
            return mockMvc.perform(patch("/api/v1/workspaces/" + workspaceId + "/members/" + admin2.getId() + "/role")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "role": "MEMBER"
                                    }
                                    """))
                    .andReturn().getResponse().getStatus();
        };

        try {
            Future<Integer> f1 = executor.submit(demoteAdmin1);
            Future<Integer> f2 = executor.submit(demoteAdmin2);
            assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
            startLatch.countDown();

            int s1 = f1.get(10, TimeUnit.SECONDS);
            int s2 = f2.get(10, TimeUnit.SECONDS);
            assertThat(List.of(s1, s2)).containsExactlyInAnyOrder(200, 409);
            assertThat(workspaceMemberRepository.countByIdWorkspaceIdAndRole(workspaceId, WorkspaceRole.ADMIN))
                    .isEqualTo(1);
        } finally {
            executor.shutdownNow();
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

    private UUID createWorkspace(String token, String name, String description) throws Exception {
        String body = description == null
                ? """
                  {"name": "%s"}
                  """.formatted(name)
                : """
                  {"name": "%s", "description": "%s"}
                  """.formatted(name, description);

        MvcResult result = mockMvc.perform(post("/api/v1/workspaces")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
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

    private String extractJsonField(String json, String fieldName) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(fieldName) + "\":\"([^\"]+)\"").matcher(json);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}
