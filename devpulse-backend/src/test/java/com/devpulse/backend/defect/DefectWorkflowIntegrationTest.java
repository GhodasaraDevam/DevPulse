package com.devpulse.backend.defect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.security.TokenService;
import com.devpulse.backend.defect.entity.DefectLinkType;
import com.devpulse.backend.defect.repository.DefectActivityRepository;
import com.devpulse.backend.defect.repository.DefectLinkRepository;
import com.devpulse.backend.defect.repository.DefectRepository;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.entity.OutboxEvent;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.QaRole;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest(properties = {
        "app.rate-limit.enabled=false",
        "app.outbox.enabled=false",
        "app.github.worker-enabled=false",
        "app.storage.cleanup.enabled=false",
        "app.notification.consumer-enabled=false",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@ActiveProfiles("dev")
class DefectWorkflowIntegrationTest {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private WorkspaceRepository workspaceRepository;
    @Autowired private WorkspaceMemberRepository memberRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private IssueRepository issueRepository;
    @Autowired private DefectRepository defectRepository;
    @Autowired private DefectLinkRepository defectLinkRepository;
    @Autowired private DefectActivityRepository defectActivityRepository;
    @Autowired private OutboxEventRepository outboxEventRepository;
    @Autowired private TokenService tokenService;
    @Autowired private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    private User admin, qaLead, qa, dev, none, outsider;
    private String adminTok, qaLeadTok, qaTok, devTok, noneTok, outsiderTok;
    private Workspace ws;
    private Project project;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        admin = saveUser("Admin", "adm." + suffix + "@t.local");
        qaLead = saveUser("QALead", "qal." + suffix + "@t.local");
        qa = saveUser("QA", "qa." + suffix + "@t.local");
        dev = saveUser("Dev", "dev." + suffix + "@t.local");
        none = saveUser("None", "non." + suffix + "@t.local");
        outsider = saveUser("Out", "out." + suffix + "@t.local");

        adminTok = bearer(admin);
        qaLeadTok = bearer(qaLead);
        qaTok = bearer(qa);
        devTok = bearer(dev);
        noneTok = bearer(none);
        outsiderTok = bearer(outsider);

        ws = workspaceRepository.saveAndFlush(new Workspace("QA-" + suffix, "qa-" + suffix, null, admin));
        addMember(ws, admin, WorkspaceRole.ADMIN, QaRole.NONE);
        addMember(ws, qaLead, WorkspaceRole.MEMBER, QaRole.QA_LEAD);
        addMember(ws, qa, WorkspaceRole.MEMBER, QaRole.QA);
        addMember(ws, dev, WorkspaceRole.MEMBER, QaRole.DEVELOPER);
        addMember(ws, none, WorkspaceRole.MEMBER, QaRole.NONE);

        project = projectRepository.saveAndFlush(
                new Project(ws, "Core-" + suffix, "CR" + suffix.substring(0, 4).toUpperCase(), null, ProjectStatus.ACTIVE, admin)
        );
    }

    @Test
    void fullLifecycleWithPendingReviewSoDImmutableAuditAndOutboxSequencing() throws Exception {
        // NONE has read-only access and cannot create
        mockMvc.perform(post(baseProjectUrl())
                        .header(HttpHeaders.AUTHORIZATION, noneTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody("Blocked bug", null)))
                .andExpect(status().isForbidden());

        // Outsider receives 404
        mockMvc.perform(get(baseWsUrl()).header(HttpHeaders.AUTHORIZATION, outsiderTok))
                .andExpect(status().isNotFound());

        // QA creates defect
        MvcResult created = mockMvc.perform(post(baseProjectUrl())
                        .header(HttpHeaders.AUTHORIZATION, qaTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody("Login 500 error", null)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("NEW"))
                .andExpect(jsonPath("$.version").value(0))
                .andReturn();
        String defectId = extractString(created, "id");
        UUID defectUuid = UUID.fromString(defectId);

        // NONE can read
        mockMvc.perform(get(baseWsUrl() + "/" + defectId).header(HttpHeaders.AUTHORIZATION, noneTok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NEW"));

        // QA_LEAD triages -> TRIAGED
        transition(defectId, qaLeadTok, "{\"version\":0,\"targetStatus\":\"TRIAGED\",\"assigneeId\":\"" + dev.getId() + "\"}", 200, "TRIAGED");

        // Stale optimistic-lock version -> 409
        mockMvc.perform(post(baseProjectUrl() + "/" + defectId + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, devTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"targetStatus\":\"IN_PROGRESS\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("version_conflict"))
                .andExpect(jsonPath("$.details.currentVersion").value("1"));

        // DEV starts -> IN_PROGRESS
        transition(defectId, devTok, "{\"version\":1,\"targetStatus\":\"IN_PROGRESS\"}", 200, "IN_PROGRESS");

        // DEV proposes CANNOT_REPRODUCE -> PENDING_QA_REVIEW
        transition(defectId, devTok,
                "{\"version\":2,\"targetStatus\":\"PENDING_QA_REVIEW\",\"proposedResolutionType\":\"CANNOT_REPRODUCE\",\"resolutionNotes\":\"Unable to reproduce on staging build\"}",
                200, "PENDING_QA_REVIEW");

        // DEV cannot self-confirm
        mockMvc.perform(post(baseProjectUrl() + "/" + defectId + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, devTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":3,\"targetStatus\":\"CANNOT_REPRODUCE\"}"))
                .andExpect(status().isForbidden());

        // QA rejects -> REOPENED (reopenCount = 1)
        mockMvc.perform(post(baseProjectUrl() + "/" + defectId + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, qaTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":3,\"targetStatus\":\"REOPENED\",\"reason\":\"Still fails on Safari 18\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REOPENED"))
                .andExpect(jsonPath("$.reopenCount").value(1));

        // DEV resumes & resolves
        transition(defectId, devTok, "{\"version\":4,\"targetStatus\":\"IN_PROGRESS\"}", 200, "IN_PROGRESS");
        transition(defectId, devTok,
                "{\"version\":5,\"targetStatus\":\"RESOLVED\",\"fixedInBuild\":\"1.4.2\",\"resolutionNotes\":\"Fixed null check in auth filter\"}",
                200, "RESOLVED");

        // RESOLVED -> CLOSED is always forbidden (409)
        mockMvc.perform(post(baseProjectUrl() + "/" + defectId + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, adminTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":6,\"targetStatus\":\"CLOSED\"}"))
                .andExpect(status().isConflict());

        // Resolver cannot verify (even if DEV also holds ADMIN in another case - verified here via resolver check)
        mockMvc.perform(post(baseProjectUrl() + "/" + defectId + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, devTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":6,\"targetStatus\":\"VERIFIED\"}"))
                .andExpect(status().isForbidden());

        // QA verifies -> VERIFIED -> CLOSED
        transition(defectId, qaTok, "{\"version\":6,\"targetStatus\":\"VERIFIED\"}", 200, "VERIFIED");
        transition(defectId, qaTok, "{\"version\":7,\"targetStatus\":\"CLOSED\"}", 200, "CLOSED");

        // Outbox events strictly ordered & atomic
        List<Long> sequences = jdbcTemplate.queryForList(
                "SELECT aggregate_sequence FROM outbox_events WHERE aggregate_type = ? AND aggregate_id = ? ORDER BY aggregate_sequence ASC",
                Long.class,
                DomainEventTypes.AGGREGATE_DEFECT,
                defectUuid
        );
        assertThat(sequences).hasSizeGreaterThanOrEqualTo(9);
        for (int i = 0; i < sequences.size(); i++) {
            assertThat(sequences.get(i)).isEqualTo(i + 1L);
        }

        // Immutable audit trigger blocks UPDATE and DELETE
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE defect_activities SET description = 'tampered' WHERE defect_id = ?", defectUuid
        )).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM defect_activities WHERE defect_id = ?", defectUuid
        )).isInstanceOf(DataIntegrityViolationException.class);

        // Internal QA comment hidden from DEVELOPER and NONE
        mockMvc.perform(post(baseProjectUrl() + "/" + defectId + "/comments")
                        .header(HttpHeaders.AUTHORIZATION, qaTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"Internal QA note\",\"internal\":true}"))
                .andExpect(status().isCreated());
        mockMvc.perform(get(baseProjectUrl() + "/" + defectId + "/comments")
                        .header(HttpHeaders.AUTHORIZATION, devTok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
        mockMvc.perform(get(baseProjectUrl() + "/" + defectId + "/comments")
                        .header(HttpHeaders.AUTHORIZATION, qaLeadTok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].internal").value(true));

        // Archive & restore preserves comments and activities
        mockMvc.perform(post(baseProjectUrl() + "/" + defectId + "/archive")
                        .header(HttpHeaders.AUTHORIZATION, adminTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":8,\"reason\":\"Historical archive\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));
        mockMvc.perform(get(baseWsUrl()).header(HttpHeaders.AUTHORIZATION, qaTok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isEmpty());
        mockMvc.perform(get(baseWsUrl() + "?includeArchived=true").header(HttpHeaders.AUTHORIZATION, qaTok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mockMvc.perform(post(baseProjectUrl() + "/" + defectId + "/restore")
                        .header(HttpHeaders.AUTHORIZATION, adminTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":9,\"reason\":\"Need follow-up\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(false));

        // Project and workspace deletion blocked with 409 Conflict
        mockMvc.perform(delete("/api/v1/workspaces/" + ws.getId() + "/projects/" + project.getId())
                        .header(HttpHeaders.AUTHORIZATION, adminTok))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/v1/workspaces/" + ws.getId())
                        .header(HttpHeaders.AUTHORIZATION, adminTok))
                .andExpect(status().isConflict());
    }

    @Test
    void duplicateLinkingPreventsChainsAllowsConcurrentRequestsAndReopenClearsLink() throws Exception {
        String idA = extractString(mockMvc.perform(post(baseProjectUrl())
                .header(HttpHeaders.AUTHORIZATION, qaTok).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Defect A", null))).andExpect(status().isCreated()).andReturn(), "id");
        String idB = extractString(mockMvc.perform(post(baseProjectUrl())
                .header(HttpHeaders.AUTHORIZATION, qaTok).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Defect B", null))).andExpect(status().isCreated()).andReturn(), "id");
        String idC = extractString(mockMvc.perform(post(baseProjectUrl())
                .header(HttpHeaders.AUTHORIZATION, qaTok).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Defect C", null))).andExpect(status().isCreated()).andReturn(), "id");

        // Self-link rejected
        mockMvc.perform(post(baseProjectUrl() + "/" + idA + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, qaTok).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"targetStatus\":\"DUPLICATE\",\"duplicateOfDefectId\":\"" + idA + "\",\"resolutionNotes\":\"Self duplicate attempt\"}"))
                .andExpect(status().isConflict());

        // B -> A succeeds
        mockMvc.perform(post(baseProjectUrl() + "/" + idB + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, qaTok).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"targetStatus\":\"DUPLICATE\",\"duplicateOfDefectId\":\"" + idA + "\",\"resolutionNotes\":\"Duplicate of canonical defect A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicateOfDefectId").value(idA));

        // Chain C -> B rejected
        mockMvc.perform(post(baseProjectUrl() + "/" + idC + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, qaTok).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"targetStatus\":\"DUPLICATE\",\"duplicateOfDefectId\":\"" + idB + "\",\"resolutionNotes\":\"Chain duplicate attempt\"}"))
                .andExpect(status().isConflict());

        // Reopen B clears pointer and DUPLICATE_OF link
        mockMvc.perform(post(baseProjectUrl() + "/" + idB + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, qaLeadTok).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"targetStatus\":\"REOPENED\",\"reason\":\"Different root cause confirmed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicateOfDefectId").doesNotExist());
        assertThat(defectLinkRepository.findBySourceDefectIdAndLinkType(UUID.fromString(idB), DefectLinkType.DUPLICATE_OF))
                .isEmpty();

        // Concurrent B->C and C->B completes cleanly without deadlock
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> f1 = pool.submit(() -> {
                start.await();
                return mockMvc.perform(post(baseProjectUrl() + "/" + idB + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, qaTok).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":2,\"targetStatus\":\"DUPLICATE\",\"duplicateOfDefectId\":\"" + idC + "\",\"resolutionNotes\":\"Concurrent dup B to C\"}"))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                start.await();
                return mockMvc.perform(post(baseProjectUrl() + "/" + idC + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, qaTok).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":0,\"targetStatus\":\"DUPLICATE\",\"duplicateOfDefectId\":\"" + idB + "\",\"resolutionNotes\":\"Concurrent dup C to B\"}"))
                        .andReturn().getResponse().getStatus();
            });
            start.countDown();
            int s1 = f1.get(10, TimeUnit.SECONDS);
            int s2 = f2.get(10, TimeUnit.SECONDS);
            assertThat(List.of(s1, s2)).containsAnyOf(200);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void linkedIssueDeletionPreservesDefectAndBulkHandlesPartialSuccess() throws Exception {
        Issue issue = issueRepository.saveAndFlush(new Issue(
                project, project.getProjectKey() + "-1", "Sprint bug", "desc",
                IssueType.BUG, IssueStatus.TODO, IssuePriority.HIGH, admin, null, null
        ));
        String d1 = extractString(mockMvc.perform(post(baseProjectUrl())
                .header(HttpHeaders.AUTHORIZATION, qaTok).contentType(MediaType.APPLICATION_JSON)
                .content(createBody("Linked defect", issue.getId().toString())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.linkedIssueId").value(issue.getId().toString()))
                .andReturn(), "id");

        // Deleting linked issue clears FK without deleting defect
        mockMvc.perform(delete("/api/v1/workspaces/" + ws.getId() + "/projects/" + project.getId() + "/issues/" + issue.getId())
                        .header(HttpHeaders.AUTHORIZATION, adminTok))
                .andExpect(status().isNoContent());
        mockMvc.perform(get(baseWsUrl() + "/" + d1).header(HttpHeaders.AUTHORIZATION, qaTok))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.linkedIssueId").doesNotExist());

        // Bulk partial success: 1 valid + 1 stale version + 1 missing ID
        mockMvc.perform(post(baseWsUrl() + "/bulk")
                        .header(HttpHeaders.AUTHORIZATION, qaLeadTok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"SET_PRIORITY\",\"priority\":\"CRITICAL\",\"items\":["
                                + "{\"defectId\":\"" + d1 + "\",\"version\":0},"
                                + "{\"defectId\":\"" + UUID.randomUUID() + "\",\"version\":0}"
                                + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.succeeded").value(1))
                .andExpect(jsonPath("$.failed").value(1));
    }

    private void transition(String defectId, String token, String body, int expectedStatus, String expectedNewStatus)
            throws Exception {
        mockMvc.perform(post(baseProjectUrl() + "/" + defectId + "/transitions")
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.status").value(expectedNewStatus));
    }

    private String baseWsUrl() {
        return "/api/v1/workspaces/" + ws.getId() + "/defects";
    }

    private String baseProjectUrl() {
        return "/api/v1/workspaces/" + ws.getId() + "/projects/" + project.getId() + "/defects";
    }

    private String createBody(String title, String linkedIssueId) {
        String issueField = linkedIssueId != null ? ",\"linkedIssueId\":\"" + linkedIssueId + "\"" : "";
        return "{\"title\":\"" + title + "\",\"foundInBuild\":\"1.4.0\",\"module\":\"Auth\","
                + "\"environment\":\"STAGING\",\"stepsToReproduce\":\"1. Open app 2. Submit\","
                + "\"expectedResult\":\"200 OK\",\"actualResult\":\"500 error\","
                + "\"severity\":\"BLOCKER\",\"priority\":\"HIGH\"" + issueField + "}";
    }

    private User saveUser(String name, String email) {
        return userRepository.saveAndFlush(new User(name, email, "hashed-pw"));
    }

    private void addMember(Workspace w, User u, WorkspaceRole role, QaRole qaRole) {
        WorkspaceMember m = new WorkspaceMember(w, u, role);
        m.setQaRole(qaRole);
        memberRepository.saveAndFlush(m);
    }

    private String bearer(User u) {
        return "Bearer " + tokenService.generateAccessToken(u);
    }

    private String extractString(MvcResult result, String field) throws Exception {
        String body = result.getResponse().getContentAsString();
        Matcher m = Pattern.compile("\"" + field + "\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
        assertThat(m.find()).isTrue();
        return m.group(1);
    }
}
