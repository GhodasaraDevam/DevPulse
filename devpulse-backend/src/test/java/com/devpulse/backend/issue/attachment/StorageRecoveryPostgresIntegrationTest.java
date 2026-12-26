package com.devpulse.backend.issue.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.security.TokenService;
import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import com.devpulse.backend.issue.attachment.entity.IssueAttachment;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupTask;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageException;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService;
import com.devpulse.backend.issue.attachment.service.IssueAttachmentService;
import com.devpulse.backend.issue.attachment.service.PendingDeletionReconciler;
import com.devpulse.backend.issue.attachment.service.StorageCleanupAdminService;
import com.devpulse.backend.issue.attachment.service.StorageCleanupTaskConflictException;
import com.devpulse.backend.issue.attachment.service.StorageCleanupWorker;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;

@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_POSTGRES_URL:jdbc:postgresql://localhost:5434/devpulse_isolated_test}",
        "spring.datasource.username=${TEST_POSTGRES_USER:test_user}",
        "spring.datasource.password=${TEST_POSTGRES_PASSWORD:test_pass}",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "app.auth.jwt.secret=isolated-test-jwt-secret-key-min-32-bytes-long",
        "app.github.webhook-secret=isolated-test-github-webhook-secret",
        "app.storage.endpoint=${TEST_MINIO_ENDPOINT:http://localhost:19000}",
        "app.storage.access-key=${TEST_MINIO_ACCESS_KEY:isolated-access}",
        "app.storage.secret-key=${TEST_MINIO_SECRET_KEY:isolated-secret}",
        "app.outbox.enabled=false",
        "app.github.worker-enabled=false",
        "app.storage.cleanup.enabled=false",
        "app.storage.cleanup.reconciliation-enabled=false",
        "app.storage.cleanup.pending-deletion-grace-seconds=0",
        "app.websocket.bridge-enabled=false",
        "app.notification.consumer-enabled=false",
        "app.websocket.allowed-origins=http://localhost:5173",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
class StorageRecoveryPostgresIntegrationTest {

    @MockitoBean
    private S3Client s3Client;

    @MockitoBean
    private AttachmentStorageService storageService;

    @MockitoSpyBean
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceMemberRepository workspaceMemberRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private IssueAttachmentRepository attachmentRepository;

    @Autowired
    private StorageCleanupTaskRepository taskRepository;

    @Autowired
    private IssueAttachmentService attachmentService;

    @Autowired
    private StorageCleanupAdminService adminService;

    @Autowired
    private StorageCleanupWorker cleanupWorker;

    @Autowired
    private PendingDeletionReconciler reconciler;

    private MockMvc mockMvc;
    private User admin;
    private User maintainer;
    private User member;
    private User outsider;
    private Workspace workspace;
    private Project project;
    private Issue issue;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        reset(storageService, outboxEventRepository);
        jdbcTemplate.execute(
                "TRUNCATE TABLE storage_cleanup_tasks, outbox_events, issue_activities, issue_attachments, issues, projects, workspace_members, workspaces, users CASCADE"
        );

        admin = userRepository.saveAndFlush(new User("Admin", "rec-admin@devpulse.local", "hash"));
        maintainer = userRepository.saveAndFlush(new User("Maintainer", "rec-maint@devpulse.local", "hash"));
        member = userRepository.saveAndFlush(new User("Member", "rec-member@devpulse.local", "hash"));
        outsider = userRepository.saveAndFlush(new User("Outsider", "rec-outsider@devpulse.local", "hash"));

        workspace = workspaceRepository.saveAndFlush(new Workspace("Rec WS", "rec-ws", null, admin));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspace, admin, WorkspaceRole.ADMIN));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspace, maintainer, WorkspaceRole.MAINTAINER));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspace, member, WorkspaceRole.MEMBER));

        project = projectRepository.saveAndFlush(
                new Project(workspace, "Rec Proj", "RP1", null, ProjectStatus.ACTIVE, admin)
        );
        issue = issueRepository.saveAndFlush(new Issue(
                project, "RP1-1", "Recovery issue", null,
                IssueType.TASK, IssueStatus.TODO, IssuePriority.MEDIUM, admin, null, null
        ));
    }

    @AfterEach
    void tearDown() {
        reset(storageService, outboxEventRepository);
        jdbcTemplate.execute(
                "TRUNCATE TABLE storage_cleanup_tasks, outbox_events, issue_activities, issue_attachments, issues, projects, workspace_members, workspaces, users CASCADE"
        );
    }

    @Test
    void uploadMetadataFailureWithSuccessfulCompensationCreatesNoCleanupTask() {
        doNothing().when(storageService).store(anyString(), any(), anyLong(), anyString());
        doNothing().when(storageService).delete(anyString());
        doThrow(new IllegalStateException("Simulated outbox DB failure")).when(outboxEventRepository).save(any());

        assertThatThrownBy(() -> attachmentService.uploadAttachment(
                workspace.getId(), project.getId(), issue.getId(), admin.getId(), textFile("ok-comp.txt")
        )).isInstanceOf(IllegalStateException.class);

        verify(storageService).delete(anyString());
        assertThat(attachmentRepository.findAll()).isEmpty();
        assertThat(taskRepository.findAll()).isEmpty();
    }

    @Test
    void uploadMetadataFailureWithFailedCompensationCreatesDurableCleanupTaskAndPreservesOriginalException() {
        doNothing().when(storageService).store(anyString(), any(), anyLong(), anyString());
        doThrow(new AttachmentStorageException("MinIO down")).when(storageService).delete(anyString());
        doThrow(new IllegalStateException("Simulated outbox DB failure")).when(outboxEventRepository).save(any());

        assertThatThrownBy(() -> attachmentService.uploadAttachment(
                workspace.getId(), project.getId(), issue.getId(), admin.getId(), textFile("fail-comp.txt")
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Simulated outbox DB failure");

        assertThat(attachmentRepository.findAll()).isEmpty();
        List<StorageCleanupTask> tasks = taskRepository.findAll();
        assertThat(tasks).hasSize(1);
        StorageCleanupTask task = tasks.getFirst();
        assertThat(task.getWorkspaceId()).isEqualTo(workspace.getId());
        assertThat(task.getProjectId()).isEqualTo(project.getId());
        assertThat(task.getStorageKey()).startsWith("issues/" + issue.getId() + "/");
        assertThat(task.getStatus()).isEqualTo(StorageCleanupStatus.PENDING);
    }

    @Test
    void failedCleanupTaskInspectionAndRetryEnforcesAdminAuthorization() throws Exception {
        StorageCleanupTask failed = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/test/failed-1");
        failed.setStatus(StorageCleanupStatus.FAILED);
        failed.setAttempts(5);
        failed.setLastError("MinIO timeout");
        failed = taskRepository.saveAndFlush(failed);

        String adminToken = tokenService.generateAccessToken(admin);
        String maintToken = tokenService.generateAccessToken(maintainer);
        String memberToken = tokenService.generateAccessToken(member);
        String outsiderToken = tokenService.generateAccessToken(outsider);

        String listUrl = "/api/v1/workspaces/" + workspace.getId() + "/storage-cleanup/failed";
        String retryUrl = "/api/v1/workspaces/" + workspace.getId() + "/storage-cleanup/tasks/" + failed.getId() + "/retry";

        mockMvc.perform(get(listUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + maintToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(listUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(listUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(post(retryUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + maintToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(retryUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(listUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(failed.getId().toString()))
                .andExpect(jsonPath("$.items[0].status").value("FAILED"))
                .andExpect(jsonPath("$.items[0].attempts").value(5))
                .andExpect(jsonPath("$.items[0].lastError").value("MinIO timeout"));

        mockMvc.perform(post(retryUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(failed.getId().toString()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.attempts").value(0));

        doNothing().when(storageService).delete("issues/test/failed-1");
        assertThat(cleanupWorker.processNextBatch()).isEqualTo(1);
        assertThat(taskRepository.findById(failed.getId()).orElseThrow().getStatus())
                .isEqualTo(StorageCleanupStatus.COMPLETED);
    }

    @Test
    void retryRejectsProcessingAndCompletedTasksWithConflict() throws Exception {
        StorageCleanupTask processing = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/test/proc");
        processing.setStatus(StorageCleanupStatus.PROCESSING);
        processing.setClaimToken(UUID.randomUUID());
        processing.setLockedAt(Instant.now());
        processing = taskRepository.saveAndFlush(processing);

        StorageCleanupTask completed = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/test/comp");
        completed.setStatus(StorageCleanupStatus.COMPLETED);
        completed.setCompletedAt(Instant.now());
        completed = taskRepository.saveAndFlush(completed);

        String adminToken = tokenService.generateAccessToken(admin);

        mockMvc.perform(post("/api/v1/workspaces/" + workspace.getId()
                        + "/storage-cleanup/tasks/" + processing.getId() + "/retry")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/workspaces/" + workspace.getId()
                        + "/storage-cleanup/tasks/" + completed.getId() + "/retry")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isConflict());
    }

    @Test
    void concurrentAdminRetriesAllowAtMostOneSuccessAndRejectConflict() throws Exception {
        StorageCleanupTask failed = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/test/race");
        failed.setStatus(StorageCleanupStatus.FAILED);
        failed.setAttempts(5);
        final UUID taskId = taskRepository.saveAndFlush(failed).getId();

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Runnable attempt = () -> {
                ready.countDown();
                try {
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    adminService.retryFailedTask(workspace.getId(), taskId, admin.getId());
                    successes.incrementAndGet();
                } catch (StorageCleanupTaskConflictException ex) {
                    conflicts.incrementAndGet();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            };
            Future<?> f1 = pool.submit(attempt);
            Future<?> f2 = pool.submit(attempt);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            f1.get(10, TimeUnit.SECONDS);
            f2.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(successes.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);
        assertThat(taskRepository.findById(taskId).orElseThrow().getStatus())
                .isEqualTo(StorageCleanupStatus.PENDING);
    }

    @Test
    void pendingDeletionReconcilesAbsentObjectWithoutCleanupTask() {
        String key = "issues/" + issue.getId() + "/absent.txt";
        IssueAttachment att = new IssueAttachment(issue, admin, "absent.txt", key, "text/plain", 12L, "a".repeat(64));
        att.setStatus(AttachmentStatus.PENDING_DELETION);
        att = attachmentRepository.saveAndFlush(att);

        when(storageService.exists(key)).thenReturn(false);

        int count = reconciler.reconcilePendingDeletions();
        assertThat(count).isEqualTo(1);
        assertThat(attachmentRepository.findById(att.getId())).isEmpty();
        assertThat(taskRepository.findAll()).isEmpty();
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.ISSUE_ATTACHMENT_DELETED))
                .hasSize(1);
        Integer activityCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM issue_activities WHERE activity_type = ?",
                Integer.class,
                IssueActivityType.ATTACHMENT_DELETED.name()
        );
        assertThat(activityCount).isEqualTo(1);

        // Repeated run is a no-op with no duplicate side effects
        assertThat(reconciler.reconcilePendingDeletions()).isZero();
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.ISSUE_ATTACHMENT_DELETED))
                .hasSize(1);
    }

    @Test
    void pendingDeletionReconcilesExistingObjectByQueueingDurableCleanupTask() {
        String key = "issues/" + issue.getId() + "/still-there.txt";
        IssueAttachment att = new IssueAttachment(issue, admin, "still-there.txt", key, "text/plain", 15L, "b".repeat(64));
        att.setStatus(AttachmentStatus.PENDING_DELETION);
        att = attachmentRepository.saveAndFlush(att);

        when(storageService.exists(key)).thenReturn(true);

        int count = reconciler.reconcilePendingDeletions();
        assertThat(count).isEqualTo(1);
        assertThat(attachmentRepository.findById(att.getId())).isEmpty();
        assertThat(taskRepository.findAll()).hasSize(1)
                .first()
                .satisfies(t -> {
                    assertThat(t.getStorageKey()).isEqualTo(key);
                    assertThat(t.getStatus()).isEqualTo(StorageCleanupStatus.PENDING);
                });
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.ISSUE_ATTACHMENT_DELETED))
                .hasSize(1);
    }

    @Test
    void pendingDeletionSurvivesMinioUnavailabilityAndRecoversOnNextRun() {
        String key = "issues/" + issue.getId() + "/minio-down.txt";
        IssueAttachment att = new IssueAttachment(issue, admin, "minio-down.txt", key, "text/plain", 20L, "c".repeat(64));
        att.setStatus(AttachmentStatus.PENDING_DELETION);
        att = attachmentRepository.saveAndFlush(att);

        when(storageService.exists(key)).thenThrow(new AttachmentStorageException("MinIO unreachable"));

        assertThat(reconciler.reconcilePendingDeletions()).isZero();
        assertThat(attachmentRepository.findById(att.getId())).isPresent();
        assertThat(attachmentRepository.findById(att.getId()).orElseThrow().getStatus())
                .isEqualTo(AttachmentStatus.PENDING_DELETION);
        assertThat(taskRepository.findAll()).isEmpty();
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.ISSUE_ATTACHMENT_DELETED))
                .isEmpty();

        reset(storageService);
        when(storageService.exists(key)).thenReturn(false);

        assertThat(reconciler.reconcilePendingDeletions()).isEqualTo(1);
        assertThat(attachmentRepository.findById(att.getId())).isEmpty();
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.ISSUE_ATTACHMENT_DELETED))
                .hasSize(1);
    }

    private static MockMultipartFile textFile(String filename) {
        return new MockMultipartFile(
                "file",
                filename,
                "text/plain",
                ("content-" + filename).getBytes(StandardCharsets.UTF_8)
        );
    }
}
