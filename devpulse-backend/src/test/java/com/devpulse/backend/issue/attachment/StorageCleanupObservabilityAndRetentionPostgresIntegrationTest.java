package com.devpulse.backend.issue.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.security.TokenService;
import com.devpulse.backend.issue.attachment.config.StorageCleanupHealthIndicator;
import com.devpulse.backend.issue.attachment.config.StorageCleanupProperties;
import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import com.devpulse.backend.issue.attachment.entity.IssueAttachment;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupTask;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageException;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService.StoredObjectPage;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService.StoredObjectSummary;
import com.devpulse.backend.issue.attachment.service.StorageCleanupRetentionJob;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueRepository;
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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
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
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketResponse;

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
        "app.storage.cleanup.retention-enabled=false",
        "app.storage.cleanup.completed-retention-days=30",
        "app.storage.cleanup.failed-retention-days=90",
        "app.storage.cleanup.retention-batch-size=2",
        "app.storage.cleanup.health-pending-age-threshold-seconds=60",
        "app.storage.cleanup.health-pending-deletion-age-threshold-seconds=60",
        "app.websocket.bridge-enabled=false",
        "app.notification.consumer-enabled=false",
        "app.websocket.allowed-origins=http://localhost:5173",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
class StorageCleanupObservabilityAndRetentionPostgresIntegrationTest {

    @MockitoBean
    private S3Client s3Client;

    @MockitoBean
    private AttachmentStorageService storageService;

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
    private StorageCleanupHealthIndicator cleanupHealthIndicator;

    @Autowired
    private StorageCleanupRetentionJob retentionJob;

    @Autowired
    private StorageCleanupProperties cleanupProperties;

    private MockMvc mockMvc;
    private User admin;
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
        reset(s3Client, storageService);
        when(s3Client.headBucket(any(HeadBucketRequest.class)))
                .thenReturn(HeadBucketResponse.builder().build());
        jdbcTemplate.execute(
                "TRUNCATE TABLE storage_cleanup_tasks, outbox_events, issue_activities, issue_attachments, issues, projects, workspace_members, workspaces, users CASCADE"
        );

        admin = userRepository.saveAndFlush(new User("Admin", "obs-admin@devpulse.local", "hash"));
        member = userRepository.saveAndFlush(new User("Member", "obs-member@devpulse.local", "hash"));
        outsider = userRepository.saveAndFlush(new User("Outsider", "obs-outsider@devpulse.local", "hash"));
        workspace = workspaceRepository.saveAndFlush(new Workspace("Obs WS", "obs-ws", null, admin));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspace, admin, WorkspaceRole.ADMIN));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspace, member, WorkspaceRole.MEMBER));
        project = projectRepository.saveAndFlush(
                new Project(workspace, "Obs Proj", "OP1", null, ProjectStatus.ACTIVE, admin)
        );
        issue = issueRepository.saveAndFlush(new Issue(
                project, "OP1-1", "Obs issue", null,
                IssueType.TASK, IssueStatus.TODO, IssuePriority.MEDIUM, admin, null, null
        ));
    }

    @AfterEach
    void tearDown() {
        reset(s3Client, storageService);
        jdbcTemplate.execute(
                "TRUNCATE TABLE storage_cleanup_tasks, outbox_events, issue_activities, issue_attachments, issues, projects, workspace_members, workspaces, users CASCADE"
        );
    }

    @Test
    void v18PartialIndexesExistAndHealthSignalsDetectFailedOldPendingAndOldPendingDeletion() throws Exception {
        List<String> indexes = jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename IN ('storage_cleanup_tasks', 'issue_attachments')",
                String.class
        );
        assertThat(indexes).contains(
                "idx_storage_cleanup_tasks_failed_created",
                "idx_storage_cleanup_tasks_completed_at",
                "idx_storage_cleanup_tasks_pending_created",
                "idx_issue_attachments_pending_deletion_created"
        );

        // MinIO unavailable does not break /actuator/health/liveness
        when(s3Client.headBucket(any(HeadBucketRequest.class)))
                .thenThrow(SdkClientException.create("MinIO unreachable"));
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        // Seed FAILED task, old PENDING task, and old PENDING_DELETION attachment
        StorageCleanupTask failed = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/1/failed");
        failed.setStatus(StorageCleanupStatus.FAILED);
        taskRepository.saveAndFlush(failed);

        StorageCleanupTask oldPending = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/1/old-pending");
        oldPending = taskRepository.saveAndFlush(oldPending);
        jdbcTemplate.update(
                "UPDATE storage_cleanup_tasks SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(180)),
                oldPending.getId()
        );

        IssueAttachment oldPd = new IssueAttachment(issue, admin, "old.txt", "issues/1/old-pd", "text/plain", 10L, "a".repeat(64));
        oldPd.setStatus(AttachmentStatus.PENDING_DELETION);
        oldPd = attachmentRepository.saveAndFlush(oldPd);
        jdbcTemplate.update(
                "UPDATE issue_attachments SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now().minusSeconds(180)),
                oldPd.getId()
        );

        Health health = cleanupHealthIndicator.health();
        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails().get("degraded")).isEqualTo(true);
        @SuppressWarnings("unchecked")
        List<String> alerts = (List<String>) health.getDetails().get("alerts");
        assertThat(alerts).containsExactlyInAnyOrder(
                "FAILED_CLEANUP_TASKS_PRESENT",
                "PENDING_CLEANUP_AGE_EXCEEDED",
                "PENDING_DELETION_AGE_EXCEEDED"
        );
    }

    @Test
    void retentionPurgesExpiredTerminalTasksRespectsBatchLimitAndPreservesActiveTasks() throws Exception {
        Instant now = Instant.now();

        StorageCleanupTask expComp1 = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/r/c1");
        expComp1.setStatus(StorageCleanupStatus.COMPLETED);
        expComp1.setCompletedAt(now.minus(40, ChronoUnit.DAYS));
        StorageCleanupTask expComp2 = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/r/c2");
        expComp2.setStatus(StorageCleanupStatus.COMPLETED);
        expComp2.setCompletedAt(now.minus(35, ChronoUnit.DAYS));
        StorageCleanupTask expComp3 = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/r/c3");
        expComp3.setStatus(StorageCleanupStatus.COMPLETED);
        expComp3.setCompletedAt(now.minus(32, ChronoUnit.DAYS));
        StorageCleanupTask freshComp = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/r/c-fresh");
        freshComp.setStatus(StorageCleanupStatus.COMPLETED);
        freshComp.setCompletedAt(now.minus(5, ChronoUnit.DAYS));

        StorageCleanupTask expFailed = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/r/f-exp");
        expFailed.setStatus(StorageCleanupStatus.FAILED);
        expFailed = taskRepository.saveAndFlush(expFailed);
        jdbcTemplate.update(
                "UPDATE storage_cleanup_tasks SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minus(100, ChronoUnit.DAYS)),
                expFailed.getId()
        );

        StorageCleanupTask freshFailed = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/r/f-fresh");
        freshFailed.setStatus(StorageCleanupStatus.FAILED);

        StorageCleanupTask oldPending = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/r/pending");
        oldPending = taskRepository.saveAndFlush(oldPending);
        jdbcTemplate.update(
                "UPDATE storage_cleanup_tasks SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minus(200, ChronoUnit.DAYS)),
                oldPending.getId()
        );

        StorageCleanupTask oldProcessing = new StorageCleanupTask(workspace.getId(), project.getId(), "issues/r/proc");
        oldProcessing.setStatus(StorageCleanupStatus.PROCESSING);
        oldProcessing.setClaimToken(UUID.randomUUID());
        oldProcessing = taskRepository.saveAndFlush(oldProcessing);
        jdbcTemplate.update(
                "UPDATE storage_cleanup_tasks SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(now.minus(200, ChronoUnit.DAYS)),
                oldProcessing.getId()
        );

        taskRepository.saveAllAndFlush(List.of(expComp1, expComp2, expComp3, freshComp, freshFailed));

        // Batch size is 2: first run deletes 2 expired COMPLETED + 1 expired FAILED = 3
        int deleted1 = retentionJob.purgeExpiredTasks();
        assertThat(deleted1).isEqualTo(3);

        // Concurrent retention execution deletes the remaining 1 expired COMPLETED cleanly
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return retentionJob.purgeExpiredTasks();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return retentionJob.purgeExpiredTasks();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(f1.get(10, TimeUnit.SECONDS) + f2.get(10, TimeUnit.SECONDS)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }

        List<String> remainingKeys = taskRepository.findAll().stream()
                .map(StorageCleanupTask::getStorageKey)
                .toList();
        assertThat(remainingKeys).containsExactlyInAnyOrder(
                "issues/r/c-fresh",
                "issues/r/f-fresh",
                "issues/r/pending",
                "issues/r/proc"
        );
    }

    @Test
    void orphanScanEnforcesAdminPaginatesReadOnlyAndHandlesMinioOutage() throws Exception {
        String trackedKey = "issues/" + issue.getId() + "/tracked";
        attachmentRepository.saveAndFlush(
                new IssueAttachment(issue, admin, "tracked.txt", trackedKey, "text/plain", 10L, "d".repeat(64))
        );
        String orphanWithTask = "issues/deleted/orphan-1";
        taskRepository.saveAndFlush(new StorageCleanupTask(workspace.getId(), project.getId(), orphanWithTask));
        String orphanWithoutTask = "issues/deleted/orphan-2";

        String adminToken = tokenService.generateAccessToken(admin);
        String memberToken = tokenService.generateAccessToken(member);
        String outsiderToken = tokenService.generateAccessToken(outsider);
        String url = "/api/v1/workspaces/" + workspace.getId() + "/storage-cleanup/orphans";

        mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + memberToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + outsiderToken))
                .andExpect(status().isNotFound());

        // Page 1 (truncated = true)
        Instant t1 = Instant.now().minusSeconds(600);
        when(storageService.listObjects(null, 2)).thenReturn(new StoredObjectPage(
                List.of(
                        new StoredObjectSummary(trackedKey, 10L, t1),
                        new StoredObjectSummary(orphanWithTask, 20L, t1)
                ),
                true,
                "token-page-2"
        ));

        mockMvc.perform(get(url + "?maxKeys=2").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scannedObjects").value(2))
                .andExpect(jsonPath("$.truncated").value(true))
                .andExpect(jsonPath("$.complete").value(false))
                .andExpect(jsonPath("$.scanStatus").value("INCOMPLETE_TRUNCATED"))
                .andExpect(jsonPath("$.nextContinuationToken").value("token-page-2"))
                .andExpect(jsonPath("$.orphans.length()").value(1))
                .andExpect(jsonPath("$.orphans[0].storageKey").value(orphanWithTask))
                .andExpect(jsonPath("$.orphans[0].cleanupTaskExists").value(true));

        // Page 2 (truncated = false) + maxKeys cap (10000 -> 200)
        when(storageService.listObjects("token-page-2", 200)).thenReturn(new StoredObjectPage(
                List.of(new StoredObjectSummary(orphanWithoutTask, 30L, t1)),
                false,
                null
        ));

        mockMvc.perform(get(url + "?continuationToken=token-page-2&maxKeys=10000")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scannedObjects").value(1))
                .andExpect(jsonPath("$.truncated").value(false))
                .andExpect(jsonPath("$.complete").value(true))
                .andExpect(jsonPath("$.scanStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.orphans.length()").value(1))
                .andExpect(jsonPath("$.orphans[0].storageKey").value(orphanWithoutTask))
                .andExpect(jsonPath("$.orphans[0].cleanupTaskExists").value(false));

        // MinIO outage returns 503 and never false complete scan
        when(storageService.listObjects(any(), anyInt()))
                .thenThrow(new AttachmentStorageException("MinIO listing failed"));
        mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isServiceUnavailable());

        // Strictly read-only: no delete or cleanup task creation occurred
        verify(storageService, never()).delete(any());
        assertThat(taskRepository.findAll()).hasSize(1);
    }
}
