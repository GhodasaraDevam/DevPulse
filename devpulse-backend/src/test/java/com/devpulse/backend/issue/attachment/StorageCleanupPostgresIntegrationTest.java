package com.devpulse.backend.issue.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.devpulse.backend.issue.attachment.entity.IssueAttachment;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupTask;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService;
import com.devpulse.backend.issue.attachment.service.IssueAttachmentNotFoundException;
import com.devpulse.backend.issue.attachment.service.StorageCleanupWorker;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueService;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectService;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import com.devpulse.backend.workspace.service.WorkspaceService;
import java.time.Instant;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
        "app.websocket.bridge-enabled=false",
        "app.notification.consumer-enabled=false",
        "app.websocket.allowed-origins=http://localhost:5173",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
class StorageCleanupPostgresIntegrationTest {

    @MockitoBean
    private S3Client s3Client;

    @MockitoBean
    private AttachmentStorageService storageService;

    @MockitoSpyBean
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private StorageCleanupTaskRepository taskRepository;

    @Autowired
    private StorageCleanupWorker cleanupWorker;

    @Autowired
    private ProjectService projectService;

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
    private IssueAttachmentRepository issueAttachmentRepository;

    @Autowired
    private IssueService issueService;

    @Autowired
    private WorkspaceService workspaceService;

    private TransactionTemplate txTemplate;

    @BeforeEach
    void setUp() {
        txTemplate = new TransactionTemplate(transactionManager);
        reset(storageService, outboxEventRepository);
        jdbcTemplate.execute("TRUNCATE TABLE storage_cleanup_tasks, outbox_events, issue_attachments, issues, projects, workspace_members, workspaces, users CASCADE");
    }

    @AfterEach
    void tearDown() {
        reset(storageService, outboxEventRepository);
        jdbcTemplate.execute("TRUNCATE TABLE storage_cleanup_tasks, outbox_events, issue_attachments, issues, projects, workspace_members, workspaces, users CASCADE");
    }

    @Test
    void flywayV13AppliedAndSchemaMetadataMatchesExpectations() {
        List<String> versions = jdbcTemplate.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = TRUE ORDER BY installed_rank",
                String.class
        );
        assertThat(versions).contains("1", "12", "13");

        List<Map<String, Object>> columns = jdbcTemplate.queryForList("""
                SELECT column_name, data_type, is_nullable
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = 'storage_cleanup_tasks'
                ORDER BY ordinal_position
                """);
        assertThat(columns).extracting(c -> c.get("column_name")).containsExactly(
                "id",
                "workspace_id",
                "project_id",
                "storage_key",
                "status",
                "attempts",
                "next_attempt_at",
                "locked_at",
                "locked_by",
                "claim_token",
                "last_error",
                "created_at",
                "completed_at"
        );

        Integer fkCount = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM information_schema.table_constraints
                WHERE table_schema = 'public'
                  AND table_name = 'storage_cleanup_tasks'
                  AND constraint_type = 'FOREIGN KEY'
                """, Integer.class);
        assertThat(fkCount).isZero();

        List<String> indexes = jdbcTemplate.queryForList(
                "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = 'storage_cleanup_tasks'",
                String.class
        );
        assertThat(indexes).contains(
                "uq_storage_cleanup_tasks_storage_key",
                "idx_storage_cleanup_tasks_pending_eligible",
                "idx_storage_cleanup_tasks_processing_locked",
                "idx_storage_cleanup_tasks_project_id"
        );
    }

    @Test
    void repositoryQueriesFilterOrderAndEnforceClaimTokenOwnership() {
        UUID wsId = UUID.randomUUID();
        UUID projId = UUID.randomUUID();
        Instant now = Instant.now();

        StorageCleanupTask eligibleOlder = new StorageCleanupTask(wsId, projId, "issues/1/older");
        eligibleOlder.setNextAttemptAt(now.minusSeconds(20));
        StorageCleanupTask eligibleNewer = new StorageCleanupTask(wsId, projId, "issues/1/newer");
        eligibleNewer.setNextAttemptAt(now.minusSeconds(5));
        StorageCleanupTask futureRetry = new StorageCleanupTask(wsId, projId, "issues/1/future");
        futureRetry.setNextAttemptAt(now.plusSeconds(120));
        StorageCleanupTask completed = new StorageCleanupTask(wsId, projId, "issues/1/completed");
        completed.setStatus(StorageCleanupStatus.COMPLETED);
        completed.setCompletedAt(now);
        StorageCleanupTask failed = new StorageCleanupTask(wsId, projId, "issues/1/failed");
        failed.setStatus(StorageCleanupStatus.FAILED);
        failed.setAttempts(5);

        taskRepository.saveAllAndFlush(List.of(eligibleNewer, eligibleOlder, futureRetry, completed, failed));

        List<StorageCleanupTask> claimed = txTemplate.execute(status ->
                taskRepository.findEligibleForClaim(now, 10)
        );
        assertThat(claimed).extracting(StorageCleanupTask::getStorageKey)
                .containsExactly("issues/1/older", "issues/1/newer");
    }

    @Test
    void concurrentClaimsReceiveDisjointTasksDeterministically() throws Exception {
        UUID wsId = UUID.randomUUID();
        UUID projId = UUID.randomUUID();
        StorageCleanupTask t1 = new StorageCleanupTask(wsId, projId, "issues/c/1");
        StorageCleanupTask t2 = new StorageCleanupTask(wsId, projId, "issues/c/2");
        taskRepository.saveAllAndFlush(List.of(t1, t2));

        CountDownLatch tx1LockedRow = new CountDownLatch(1);
        CountDownLatch releaseTx1 = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<UUID> f1 = pool.submit(() -> txTemplate.execute(status -> {
                List<StorageCleanupTask> rows = taskRepository.findEligibleForClaim(Instant.now(), 1);
                assertThat(rows).hasSize(1);
                StorageCleanupTask row = rows.getFirst();
                row.setStatus(StorageCleanupStatus.PROCESSING);
                row.setLockedAt(Instant.now());
                row.setLockedBy("worker-1");
                row.setClaimToken(UUID.randomUUID());
                taskRepository.saveAndFlush(row);
                tx1LockedRow.countDown();
                try {
                    assertThat(releaseTx1.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return row.getId();
            }));

            assertThat(tx1LockedRow.await(10, TimeUnit.SECONDS)).isTrue();

            Future<UUID> f2 = pool.submit(() -> txTemplate.execute(status -> {
                List<StorageCleanupTask> rows = taskRepository.findEligibleForClaim(Instant.now(), 1);
                assertThat(rows).hasSize(1);
                StorageCleanupTask row = rows.getFirst();
                row.setStatus(StorageCleanupStatus.PROCESSING);
                row.setLockedAt(Instant.now());
                row.setLockedBy("worker-2");
                row.setClaimToken(UUID.randomUUID());
                taskRepository.saveAndFlush(row);
                return row.getId();
            }));

            UUID id2 = f2.get(10, TimeUnit.SECONDS);
            releaseTx1.countDown();
            UUID id1 = f1.get(10, TimeUnit.SECONDS);

            assertThat(id1).isNotNull();
            assertThat(id2).isNotNull();
            assertThat(id1).isNotEqualTo(id2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void projectDeletionEnqueuesTasksAndRollsBackAtomicallyOnFailure() {
        User admin = userRepository.saveAndFlush(new User("Admin", "pg.admin@devpulse.local", "hash"));
        Workspace ws = workspaceRepository.saveAndFlush(new Workspace("PG WS", "pg-ws", null, admin));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(ws, admin, WorkspaceRole.ADMIN));
        Project proj = projectRepository.saveAndFlush(
                new Project(ws, "PG Proj", "PGP", "desc", ProjectStatus.ACTIVE, admin)
        );
        Issue issue = issueRepository.saveAndFlush(
                new Issue(proj, "PGP-1", "Issue 1", null, IssueType.TASK, IssueStatus.BACKLOG, IssuePriority.MEDIUM, admin, null, null)
        );
        String key = "issues/" + issue.getId() + "/" + UUID.randomUUID();
        issueAttachmentRepository.saveAndFlush(
                new IssueAttachment(issue, admin, "doc.txt", key, "text/plain", 10L, "a".repeat(64))
        );

        // 1. Outbox failure rolls back project delete AND cleanup task insert
        doThrow(new IllegalStateException("Simulated outbox failure"))
                .when(outboxEventRepository).save(any());

        assertThatThrownBy(() -> projectService.deleteProject(ws.getId(), proj.getId(), admin.getId()))
                .isInstanceOf(IllegalStateException.class);

        assertThat(projectRepository.findById(proj.getId())).isPresent();
        assertThat(taskRepository.findAll()).isEmpty();
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.PROJECT_DELETED)).isEmpty();

        // 2. Clean delete commits project cascade, cleanup task, and PROJECT_DELETED outbox event
        reset(outboxEventRepository);
        projectService.deleteProject(ws.getId(), proj.getId(), admin.getId());

        assertThat(projectRepository.findById(proj.getId())).isEmpty();
        assertThat(issueAttachmentRepository.findStorageKeysByProjectId(proj.getId())).isEmpty();
        assertThat(taskRepository.findAll()).hasSize(1)
                .first()
                .satisfies(task -> {
                    assertThat(task.getStorageKey()).isEqualTo(key);
                    assertThat(task.getStatus()).isEqualTo(StorageCleanupStatus.PENDING);
                });
        assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.PROJECT_DELETED))
                .hasSize(1);
    }

    @Test
    void workerOwnershipStaleClaimProtectionRecoveryAndMissingObjectHandling() {
        UUID wsId = UUID.randomUUID();
        UUID projId = UUID.randomUUID();

        // 1. Owner completes task
        StorageCleanupTask t1 = taskRepository.saveAndFlush(new StorageCleanupTask(wsId, projId, "issues/w/1"));
        List<StorageCleanupTask> claimed1 = cleanupWorker.claimNextBatch("worker-1");
        assertThat(claimed1).hasSize(1);
        doNothing().when(storageService).delete("issues/w/1");
        assertThat(cleanupWorker.processClaimedTask(claimed1.getFirst())).isTrue();

        StorageCleanupTask reloaded1 = taskRepository.findById(t1.getId()).orElseThrow();
        assertThat(reloaded1.getStatus()).isEqualTo(StorageCleanupStatus.COMPLETED);
        assertThat(reloaded1.getCompletedAt()).isNotNull();
        assertThat(reloaded1.getClaimToken()).isNull();

        // 2. Stale claim cannot complete or schedule retry after recovery + reclaim
        StorageCleanupTask t2 = new StorageCleanupTask(wsId, projId, "issues/w/2");
        t2.setStatus(StorageCleanupStatus.PROCESSING);
        UUID staleToken = UUID.randomUUID();
        t2.setClaimToken(staleToken);
        t2.setLockedAt(Instant.now().minusSeconds(120));
        t2.setLockedBy("dead-worker");
        t2 = taskRepository.saveAndFlush(t2);

        int recovered = cleanupWorker.recoverAbandonedProcessingTasks();
        assertThat(recovered).isEqualTo(1);

        List<StorageCleanupTask> reclaimed = cleanupWorker.claimNextBatch("worker-2");
        assertThat(reclaimed).hasSize(1);
        UUID freshToken = reclaimed.getFirst().getClaimToken();
        assertThat(freshToken).isNotEqualTo(staleToken);

        StorageCleanupTask staleCopy = new StorageCleanupTask(wsId, projId, "issues/w/2");
        setUuidField(staleCopy, t2.getId());
        staleCopy.setClaimToken(staleToken);
        staleCopy.setStatus(StorageCleanupStatus.PROCESSING);

        assertThat(cleanupWorker.processClaimedTask(staleCopy)).isFalse();
        assertThat(cleanupWorker.recordFailureAndScheduleRetry(t2.getId(), staleToken, new RuntimeException("stale"))).isZero();

        StorageCleanupTask stillOwnedByWorker2 = taskRepository.findById(t2.getId()).orElseThrow();
        assertThat(stillOwnedByWorker2.getStatus()).isEqualTo(StorageCleanupStatus.PROCESSING);
        assertThat(stillOwnedByWorker2.getClaimToken()).isEqualTo(freshToken);

        // 3. Missing MinIO object is treated as COMPLETED; FAILED task is never reclaimed
        doThrow(new IssueAttachmentNotFoundException("gone")).when(storageService).delete("issues/w/2");
        assertThat(cleanupWorker.processClaimedTask(reclaimed.getFirst())).isTrue();
        assertThat(taskRepository.findById(t2.getId()).orElseThrow().getStatus())
                .isEqualTo(StorageCleanupStatus.COMPLETED);

        StorageCleanupTask failedTask = new StorageCleanupTask(wsId, projId, "issues/w/failed");
        failedTask.setStatus(StorageCleanupStatus.FAILED);
        failedTask.setAttempts(5);
        taskRepository.saveAndFlush(failedTask);

        assertThat(cleanupWorker.recoverAbandonedProcessingTasks()).isZero();
        assertThat(cleanupWorker.claimNextBatch("worker-3")).isEmpty();
    }

    @Test
    void deleteIssueSchedulesCleanupTasksAndWorkerDeletesMinioObjects() {
        User admin = userRepository.save(new User("Admin", "issue-del@devpulse.local", "hash"));
        Workspace ws = workspaceRepository.save(new Workspace("Issue WS", "issue-ws", null, admin));
        workspaceMemberRepository.save(new WorkspaceMember(ws, admin, WorkspaceRole.ADMIN));
        Project proj = projectRepository.save(new Project(ws, "Issue Proj", "IP1", null, ProjectStatus.ACTIVE, admin));
        Issue issue = issueRepository.save(new Issue(
                proj, "IP1-1", "Issue to delete", null,
                IssueType.TASK, IssueStatus.TODO, IssuePriority.MEDIUM, admin, null, null
        ));

        String key1 = "workspaces/" + ws.getId() + "/projects/" + proj.getId() + "/issues/" + issue.getId() + "/1.png";
        String key2 = "workspaces/" + ws.getId() + "/projects/" + proj.getId() + "/issues/" + issue.getId() + "/2.pdf";
        issueAttachmentRepository.save(new IssueAttachment(issue, admin, "1.png", key1, "image/png", 100L, "a".repeat(64)));
        issueAttachmentRepository.save(new IssueAttachment(issue, admin, "2.pdf", key2, "application/pdf", 200L, "b".repeat(64)));

        issueService.deleteIssue(ws.getId(), proj.getId(), issue.getId(), admin.getId());

        assertThat(issueRepository.findById(issue.getId())).isEmpty();
        assertThat(issueAttachmentRepository.findAll()).isEmpty();

        List<StorageCleanupTask> tasks = taskRepository.findAll();
        assertThat(tasks).hasSize(2);
        assertThat(tasks).extracting(StorageCleanupTask::getStorageKey).containsExactlyInAnyOrder(key1, key2);
        assertThat(tasks).allSatisfy(t -> assertThat(t.getStatus()).isEqualTo(StorageCleanupStatus.PENDING));

        doNothing().when(storageService).delete(any());
        int completed = cleanupWorker.processNextBatch();
        assertThat(completed).isEqualTo(2);
        assertThat(taskRepository.findAll()).allSatisfy(t ->
                assertThat(t.getStatus()).isEqualTo(StorageCleanupStatus.COMPLETED)
        );
    }

    @Test
    void deleteIssueRollbackLeavesIssueAttachmentsAndNoCleanupTasks() {
        User admin = userRepository.save(new User("Admin", "issue-rb@devpulse.local", "hash"));
        Workspace ws = workspaceRepository.save(new Workspace("Issue RB WS", "issue-rb-ws", null, admin));
        workspaceMemberRepository.save(new WorkspaceMember(ws, admin, WorkspaceRole.ADMIN));
        Project proj = projectRepository.save(new Project(ws, "Issue RB Proj", "IRP1", null, ProjectStatus.ACTIVE, admin));
        Issue issue = issueRepository.save(new Issue(
                proj, "IRP1-1", "Rollback issue", null,
                IssueType.BUG, IssueStatus.TODO, IssuePriority.HIGH, admin, null, null
        ));

        String key = "workspaces/" + ws.getId() + "/projects/" + proj.getId() + "/issues/" + issue.getId() + "/rb.png";
        issueAttachmentRepository.save(new IssueAttachment(issue, admin, "rb.png", key, "image/png", 120L, "c".repeat(64)));

        doThrow(new RuntimeException("Simulated outbox failure")).when(outboxEventRepository).save(any());

        assertThatThrownBy(() -> issueService.deleteIssue(ws.getId(), proj.getId(), issue.getId(), admin.getId()))
                .isInstanceOf(RuntimeException.class);

        assertThat(issueRepository.findById(issue.getId())).isPresent();
        assertThat(issueAttachmentRepository.findAll()).hasSize(1);
        assertThat(taskRepository.findAll()).isEmpty();
    }

    @Test
    void deleteIssuePreservesExistingCleanupTaskOnStorageKeyConflict() {
        User admin = userRepository.save(new User("Admin", "issue-cf@devpulse.local", "hash"));
        Workspace ws = workspaceRepository.save(new Workspace("Issue CF WS", "issue-cf-ws", null, admin));
        workspaceMemberRepository.save(new WorkspaceMember(ws, admin, WorkspaceRole.ADMIN));
        Project proj = projectRepository.save(new Project(ws, "Issue CF Proj", "ICF1", null, ProjectStatus.ACTIVE, admin));
        Issue issue = issueRepository.save(new Issue(
                proj, "ICF1-1", "Conflict issue", null,
                IssueType.TASK, IssueStatus.TODO, IssuePriority.MEDIUM, admin, null, null
        ));

        String existingKey = "workspaces/" + ws.getId() + "/projects/" + proj.getId() + "/issues/" + issue.getId() + "/existing.png";
        String freshKey = "workspaces/" + ws.getId() + "/projects/" + proj.getId() + "/issues/" + issue.getId() + "/fresh.png";
        issueAttachmentRepository.save(new IssueAttachment(issue, admin, "existing.png", existingKey, "image/png", 100L, "d".repeat(64)));
        issueAttachmentRepository.save(new IssueAttachment(issue, admin, "fresh.png", freshKey, "image/png", 200L, "e".repeat(64)));

        UUID existingClaimToken = UUID.randomUUID();
        StorageCleanupTask existingTask = new StorageCleanupTask(ws.getId(), proj.getId(), existingKey);
        existingTask.setStatus(StorageCleanupStatus.PROCESSING);
        existingTask.setLockedAt(Instant.now());
        existingTask.setLockedBy("worker-existing");
        existingTask.setClaimToken(existingClaimToken);
        StorageCleanupTask savedExisting = taskRepository.saveAndFlush(existingTask);

        issueService.deleteIssue(ws.getId(), proj.getId(), issue.getId(), admin.getId());

        assertThat(issueRepository.findById(issue.getId())).isEmpty();
        StorageCleanupTask reloadedExisting = taskRepository.findById(savedExisting.getId()).orElseThrow();
        assertThat(reloadedExisting.getStatus()).isEqualTo(StorageCleanupStatus.PROCESSING);
        assertThat(reloadedExisting.getClaimToken()).isEqualTo(existingClaimToken);
        assertThat(reloadedExisting.getLockedBy()).isEqualTo("worker-existing");

        List<StorageCleanupTask> allTasks = taskRepository.findAll();
        assertThat(allTasks).hasSize(2);
        assertThat(allTasks).extracting(StorageCleanupTask::getStorageKey).containsExactlyInAnyOrder(existingKey, freshKey);
    }

    @Test
    void deleteWorkspaceSchedulesCleanupTasksAcrossProjectsAndWorkerDeletesMinioObjects() {
        User admin = userRepository.save(new User("Admin", "ws-del@devpulse.local", "hash"));
        Workspace ws = workspaceRepository.save(new Workspace("WS Del", "ws-del", null, admin));
        workspaceMemberRepository.save(new WorkspaceMember(ws, admin, WorkspaceRole.ADMIN));
        Project p1 = projectRepository.save(new Project(ws, "Proj 1", "WP1", null, ProjectStatus.ACTIVE, admin));
        Project p2 = projectRepository.save(new Project(ws, "Proj 2", "WP2", null, ProjectStatus.ACTIVE, admin));
        Issue i1 = issueRepository.save(new Issue(
                p1, "WP1-1", "Issue 1", null,
                IssueType.TASK, IssueStatus.TODO, IssuePriority.MEDIUM, admin, null, null
        ));
        Issue i2 = issueRepository.save(new Issue(
                p2, "WP2-1", "Issue 2", null,
                IssueType.BUG, IssueStatus.TODO, IssuePriority.HIGH, admin, null, null
        ));

        String k1 = "issues/" + i1.getId() + "/ws-1.png";
        String k2 = "issues/" + i2.getId() + "/ws-2.pdf";
        issueAttachmentRepository.save(new IssueAttachment(i1, admin, "ws-1.png", k1, "image/png", 100L, "1".repeat(64)));
        issueAttachmentRepository.save(new IssueAttachment(i2, admin, "ws-2.pdf", k2, "application/pdf", 200L, "2".repeat(64)));

        workspaceService.deleteWorkspace(ws.getId(), admin.getId());

        assertThat(workspaceRepository.findById(ws.getId())).isEmpty();
        assertThat(issueAttachmentRepository.findAll()).isEmpty();

        List<StorageCleanupTask> tasks = taskRepository.findAll();
        assertThat(tasks).hasSize(2);
        assertThat(tasks).extracting(StorageCleanupTask::getStorageKey).containsExactlyInAnyOrder(k1, k2);
        assertThat(tasks).allSatisfy(t -> assertThat(t.getStatus()).isEqualTo(StorageCleanupStatus.PENDING));

        doNothing().when(storageService).delete(any());
        int completed = cleanupWorker.processNextBatch();
        assertThat(completed).isEqualTo(2);
        assertThat(taskRepository.findAll()).allSatisfy(t ->
                assertThat(t.getStatus()).isEqualTo(StorageCleanupStatus.COMPLETED)
        );
    }

    @Test
    void deleteWorkspaceRollbackLeavesWorkspaceAttachmentsAndNoCleanupTasks() {
        User admin = userRepository.save(new User("Admin", "ws-rb@devpulse.local", "hash"));
        Workspace ws = workspaceRepository.save(new Workspace("WS RB", "ws-rb", null, admin));
        workspaceMemberRepository.save(new WorkspaceMember(ws, admin, WorkspaceRole.ADMIN));
        Project p1 = projectRepository.save(new Project(ws, "Proj RB", "WRB1", null, ProjectStatus.ACTIVE, admin));
        Issue i1 = issueRepository.save(new Issue(
                p1, "WRB1-1", "Issue RB", null,
                IssueType.TASK, IssueStatus.TODO, IssuePriority.MEDIUM, admin, null, null
        ));
        String key = "issues/" + i1.getId() + "/ws-rb.png";
        issueAttachmentRepository.save(new IssueAttachment(i1, admin, "ws-rb.png", key, "image/png", 100L, "3".repeat(64)));

        doThrow(new RuntimeException("Simulated outbox failure")).when(outboxEventRepository).save(any());

        assertThatThrownBy(() -> workspaceService.deleteWorkspace(ws.getId(), admin.getId()))
                .isInstanceOf(RuntimeException.class);

        assertThat(workspaceRepository.findById(ws.getId())).isPresent();
        assertThat(issueAttachmentRepository.findAll()).hasSize(1);
        assertThat(taskRepository.findAll()).isEmpty();
    }

    @Test
    void deleteProjectPreservesExistingCleanupTaskOnStorageKeyConflict() {
        User admin = userRepository.save(new User("Admin", "proj-cf@devpulse.local", "hash"));
        Workspace ws = workspaceRepository.save(new Workspace("Proj CF WS", "proj-cf-ws", null, admin));
        workspaceMemberRepository.save(new WorkspaceMember(ws, admin, WorkspaceRole.ADMIN));
        Project proj = projectRepository.save(new Project(ws, "Proj CF", "PCF1", null, ProjectStatus.ACTIVE, admin));
        Issue issue = issueRepository.save(new Issue(
                proj, "PCF1-1", "Issue CF", null,
                IssueType.TASK, IssueStatus.TODO, IssuePriority.MEDIUM, admin, null, null
        ));

        String existingKey = "issues/" + issue.getId() + "/existing.png";
        String freshKey = "issues/" + issue.getId() + "/fresh.png";
        issueAttachmentRepository.save(new IssueAttachment(issue, admin, "existing.png", existingKey, "image/png", 100L, "4".repeat(64)));
        issueAttachmentRepository.save(new IssueAttachment(issue, admin, "fresh.png", freshKey, "image/png", 200L, "5".repeat(64)));

        UUID existingClaimToken = UUID.randomUUID();
        StorageCleanupTask existingTask = new StorageCleanupTask(ws.getId(), proj.getId(), existingKey);
        existingTask.setStatus(StorageCleanupStatus.PROCESSING);
        existingTask.setLockedAt(Instant.now());
        existingTask.setLockedBy("worker-proj-existing");
        existingTask.setClaimToken(existingClaimToken);
        StorageCleanupTask savedExisting = taskRepository.saveAndFlush(existingTask);

        projectService.deleteProject(ws.getId(), proj.getId(), admin.getId());

        assertThat(projectRepository.findById(proj.getId())).isEmpty();
        StorageCleanupTask reloaded = taskRepository.findById(savedExisting.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(StorageCleanupStatus.PROCESSING);
        assertThat(reloaded.getClaimToken()).isEqualTo(existingClaimToken);
        assertThat(reloaded.getLockedBy()).isEqualTo("worker-proj-existing");

        List<StorageCleanupTask> allTasks = taskRepository.findAll();
        assertThat(allTasks).hasSize(2);
        assertThat(allTasks).extracting(StorageCleanupTask::getStorageKey).containsExactlyInAnyOrder(existingKey, freshKey);
    }

    private static void setUuidField(StorageCleanupTask target, UUID id) {
        try {
            var field = StorageCleanupTask.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(target, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
