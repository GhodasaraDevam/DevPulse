package com.devpulse.backend.issue.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.devpulse.backend.auth.security.TokenService;
import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.service.IssueActivityService;
import com.devpulse.backend.issue.attachment.config.AttachmentProperties;
import com.devpulse.backend.issue.attachment.config.StorageCleanupProperties;
import com.devpulse.backend.issue.attachment.dto.IssueAttachmentResponse;
import com.devpulse.backend.issue.attachment.entity.AttachmentStatus;
import com.devpulse.backend.issue.attachment.entity.IssueAttachment;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupTask;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageException;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService;
import com.devpulse.backend.issue.attachment.service.AttachmentValidationService;
import com.devpulse.backend.issue.attachment.service.IssueAttachmentNotFoundException;
import com.devpulse.backend.issue.attachment.service.IssueAttachmentService;
import com.devpulse.backend.issue.attachment.service.MinioAttachmentStorageService;
import com.devpulse.backend.issue.attachment.service.PendingDeletionReconciler;
import com.devpulse.backend.issue.attachment.service.StorageCleanupMetrics;
import com.devpulse.backend.issue.attachment.service.StorageCleanupRetentionJob;
import com.devpulse.backend.issue.attachment.service.StorageCleanupWorker;
import com.devpulse.backend.issue.attachment.service.StorageOrphanScanService;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueNotFoundException;
import com.devpulse.backend.issue.service.IssueService;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import com.devpulse.backend.outbox.service.OutboxEventService;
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
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;

/**
 * End-to-end storage lifecycle verification against a real ephemeral MinIO server (port 19000)
 * and isolated PostgreSQL 17 database (port 5434). Neither S3Client nor AttachmentStorageService
 * is mocked for successful storage operations.
 */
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
        "app.storage.cleanup.pending-deletion-grace-seconds=0",
        "app.storage.cleanup.max-attempts=3",
        "app.storage.cleanup.initial-backoff-seconds=1",
        "app.storage.cleanup.max-backoff-seconds=5",
        "app.storage.cleanup.lock-timeout-seconds=30",
        "app.storage.cleanup.completed-retention-days=30",
        "app.storage.cleanup.failed-retention-days=90",
        "app.storage.cleanup.retention-batch-size=2",
        "app.websocket.bridge-enabled=false",
        "app.notification.consumer-enabled=false",
        "app.websocket.allowed-origins=http://localhost:5173",
        "spring.rabbitmq.listener.simple.auto-startup=false"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RealMinioStorageLifecyclePostgresIntegrationTest {

    private static final String TEST_BUCKET = "devpulse-real-minio-test-" + UUID.randomUUID().toString().substring(0, 8);
    private static final AtomicReference<Runnable> OUTBOX_SAVE_HOOK = new AtomicReference<>();
    private static final AtomicReference<Runnable> PROJECT_LOCK_HOOK = new AtomicReference<>();

    @DynamicPropertySource
    static void registerBucketProperty(DynamicPropertyRegistry registry) {
        registry.add("app.storage.bucket", () -> TEST_BUCKET);
    }

    @TestConfiguration
    static class FailureAndConcurrencyHookConfig {
        @Bean
        static BeanPostProcessor realMinioTestHookPostProcessor() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (bean instanceof OutboxEventRepository repo) {
                        return Proxy.newProxyInstance(
                                OutboxEventRepository.class.getClassLoader(),
                                new Class<?>[]{OutboxEventRepository.class},
                                (proxy, method, args) -> {
                                    if ("save".equals(method.getName())) {
                                        Runnable hook = OUTBOX_SAVE_HOOK.get();
                                        if (hook != null) {
                                            hook.run();
                                        }
                                    }
                                    return invokeTarget(repo, method, args);
                                }
                        );
                    }
                    if (bean instanceof ProjectRepository repo) {
                        return Proxy.newProxyInstance(
                                ProjectRepository.class.getClassLoader(),
                                new Class<?>[]{ProjectRepository.class},
                                (proxy, method, args) -> {
                                    Object result = invokeTarget(repo, method, args);
                                    if ("findByIdAndWorkspaceIdForUpdate".equals(method.getName())) {
                                        Runnable hook = PROJECT_LOCK_HOOK.get();
                                        if (hook != null) {
                                            hook.run();
                                        }
                                    }
                                    return result;
                                }
                        );
                    }
                    return bean;
                }
            };
        }

        private static Object invokeTarget(Object target, java.lang.reflect.Method method, Object[] args) throws Throwable {
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException ex) {
                throw ex.getTargetException();
            }
        }
    }

    @Autowired
    private S3Client s3Client;

    @Autowired
    private AttachmentStorageService storageService;

    @Autowired
    private AttachmentProperties attachmentProperties;

    @Autowired
    private StorageCleanupProperties cleanupProperties;

    @Autowired
    private StorageCleanupMetrics storageCleanupMetrics;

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
    private StorageCleanupTaskRepository storageCleanupTaskRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxEventService outboxEventService;

    @Autowired
    private IssueActivityService issueActivityService;

    @Autowired
    private AttachmentValidationService attachmentValidationService;

    @Autowired
    private WorkspaceAuthorizationService workspaceAuthorizationService;

    @Autowired
    private IssueAttachmentService issueAttachmentService;

    @Autowired
    private IssueService issueService;

    @Autowired
    private StorageCleanupWorker storageCleanupWorker;

    @Autowired
    private PendingDeletionReconciler pendingDeletionReconciler;

    @Autowired
    private StorageCleanupRetentionJob storageCleanupRetentionJob;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        OUTBOX_SAVE_HOOK.set(null);
        PROJECT_LOCK_HOOK.set(null);
        cleanDatabase();
        emptyTestBucket();
    }

    @AfterEach
    void tearDown() {
        OUTBOX_SAVE_HOOK.set(null);
        PROJECT_LOCK_HOOK.set(null);
    }

    @AfterAll
    void deleteTestBucket() {
        try {
            emptyTestBucket();
            s3Client.deleteBucket(DeleteBucketRequest.builder().bucket(TEST_BUCKET).build());
        } catch (RuntimeException ignored) {
            // Best-effort cleanup of disposable test bucket
        }
    }

    // -------------------------------------------------------------------------
    // Section A: Basic object lifecycle against real MinIO
    // -------------------------------------------------------------------------

    @Test
    void sectionA_basicObjectLifecycleAgainstRealMinio() throws Exception {
        String key = "issues/real-minio-a/" + UUID.randomUUID() + "-hello.txt";
        byte[] payload = "DevPulse real MinIO payload 12345".getBytes(StandardCharsets.UTF_8);

        storageService.store(key, new ByteArrayInputStream(payload), payload.length, "text/plain");
        assertThat(storageService.exists(key)).isTrue();

        try (InputStream downloaded = storageService.download(key)) {
            assertThat(downloaded.readAllBytes()).isEqualTo(payload);
        }

        storageService.delete(key);
        assertThat(storageService.exists(key)).isFalse();

        // Repeated deletion is idempotent
        storageService.delete(key);
        assertThat(storageService.exists(key)).isFalse();

        // Downloading an absent object throws IssueAttachmentNotFoundException
        assertThatThrownBy(() -> storageService.download(key))
                .isInstanceOf(IssueAttachmentNotFoundException.class);
    }

    // -------------------------------------------------------------------------
    // Section B: Attachment deletion and PENDING_DELETION recovery
    // -------------------------------------------------------------------------

    @Test
    void sectionB_normalAttachmentDeletionRemovesMetadataAndRealMinioObject() {
        Fixture fixture = createFixture();
        MockMultipartFile file = new MockMultipartFile(
                "file", "design.txt", "text/plain", "attachment bytes".getBytes(StandardCharsets.UTF_8)
        );

        IssueAttachmentResponse uploaded = issueAttachmentService.uploadAttachment(
                fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), fixture.admin.getId(), file
        );
        IssueAttachment saved = attachmentRepository.findById(uploaded.id()).orElseThrow();
        String storageKey = saved.getStorageKey();
        assertThat(storageService.exists(storageKey)).isTrue();

        issueAttachmentService.deleteAttachment(
                fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), uploaded.id(), fixture.admin.getId()
        );

        assertThat(attachmentRepository.findById(uploaded.id())).isEmpty();
        assertThat(storageService.exists(storageKey)).isFalse();
    }

    @Test
    void sectionB_finalizationFailureAfterRealMinioDeleteReconcilesSafely() {
        Fixture fixture = createFixture();
        MockMultipartFile file = new MockMultipartFile(
                "file", "spec.txt", "text/plain", "spec content".getBytes(StandardCharsets.UTF_8)
        );
        IssueAttachmentResponse uploaded = issueAttachmentService.uploadAttachment(
                fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), fixture.admin.getId(), file
        );
        String storageKey = attachmentRepository.findById(uploaded.id()).orElseThrow().getStorageKey();

        // Force Tx2 finalization failure after real MinIO delete succeeds
        OUTBOX_SAVE_HOOK.set(() -> {
            throw new IllegalStateException("Simulated Tx2 DB failure");
        });

        assertThatThrownBy(() -> issueAttachmentService.deleteAttachment(
                fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), uploaded.id(), fixture.admin.getId()
        )).isInstanceOf(IllegalStateException.class);

        OUTBOX_SAVE_HOOK.set(null);

        IssueAttachment stuck = attachmentRepository.findById(uploaded.id()).orElseThrow();
        assertThat(stuck.getStatus()).isEqualTo(AttachmentStatus.PENDING_DELETION);
        assertThat(storageService.exists(storageKey)).isFalse();

        int reconciled = pendingDeletionReconciler.reconcilePendingDeletions();
        assertThat(reconciled).isEqualTo(1);
        assertThat(attachmentRepository.findById(uploaded.id())).isEmpty();
        assertThat(findTaskByStorageKey(storageKey)).isEmpty();
    }

    @Test
    void sectionB_pendingDeletionWithExistingRealObjectQueuesDurableCleanupThenWorkerDeletes() {
        Fixture fixture = createFixture();
        MockMultipartFile file = new MockMultipartFile(
                "file", "keep-until-worker.txt", "text/plain", "still in minio".getBytes(StandardCharsets.UTF_8)
        );
        IssueAttachmentResponse uploaded = issueAttachmentService.uploadAttachment(
                fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), fixture.admin.getId(), file
        );
        IssueAttachment attachment = attachmentRepository.findById(uploaded.id()).orElseThrow();
        attachment.setStatus(AttachmentStatus.PENDING_DELETION);
        attachmentRepository.saveAndFlush(attachment);
        String storageKey = attachment.getStorageKey();
        assertThat(storageService.exists(storageKey)).isTrue();

        int reconciled = pendingDeletionReconciler.reconcilePendingDeletions();
        assertThat(reconciled).isEqualTo(1);
        assertThat(attachmentRepository.findById(uploaded.id())).isEmpty();

        StorageCleanupTask task = findTaskByStorageKey(storageKey).orElseThrow();
        assertThat(task.getStatus()).isEqualTo(StorageCleanupStatus.PENDING);
        assertThat(storageService.exists(storageKey)).isTrue();

        int completed = storageCleanupWorker.processNextBatch();
        assertThat(completed).isEqualTo(1);
        assertThat(storageService.exists(storageKey)).isFalse();
        assertThat(storageCleanupTaskRepository.findById(task.getId()).orElseThrow().getStatus())
                .isEqualTo(StorageCleanupStatus.COMPLETED);
    }

    @Test
    void sectionB_pendingDeletionReconcilerPreservesRetryableStateWhenMinioUnavailable() {
        Fixture fixture = createFixture();
        MockMultipartFile file = new MockMultipartFile(
                "file", "outage.txt", "text/plain", "outage bytes".getBytes(StandardCharsets.UTF_8)
        );
        IssueAttachmentResponse uploaded = issueAttachmentService.uploadAttachment(
                fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), fixture.admin.getId(), file
        );
        IssueAttachment attachment = attachmentRepository.findById(uploaded.id()).orElseThrow();
        attachment.setStatus(AttachmentStatus.PENDING_DELETION);
        attachmentRepository.saveAndFlush(attachment);

        try (S3Client unreachableS3 = buildUnreachableS3Client()) {
            AttachmentStorageService unreachableStorage = new MinioAttachmentStorageService(
                    unreachableS3, attachmentProperties, storageCleanupMetrics
            );
            PendingDeletionReconciler outageReconciler = new PendingDeletionReconciler(
                    attachmentRepository,
                    storageCleanupTaskRepository,
                    unreachableStorage,
                    issueActivityService,
                    outboxEventService,
                    cleanupProperties,
                    transactionManager
            );

            int reconciled = outageReconciler.reconcilePendingDeletions();
            assertThat(reconciled).isZero();
        }

        IssueAttachment stillPending = attachmentRepository.findById(uploaded.id()).orElseThrow();
        assertThat(stillPending.getStatus()).isEqualTo(AttachmentStatus.PENDING_DELETION);
        assertThat(storageService.exists(stillPending.getStorageKey())).isTrue();
    }

    // -------------------------------------------------------------------------
    // Section C: Worker cleanup, idempotency, retry/failure, claim-token fencing
    // -------------------------------------------------------------------------

    @Test
    void sectionC_workerCleanupHandlesRealAndMissingObjectsAndClaimTokenFencing() {
        String existingKey = "issues/worker-c/" + UUID.randomUUID() + "-real.txt";
        String missingKey = "issues/worker-c/" + UUID.randomUUID() + "-missing.txt";
        byte[] payload = "worker delete me".getBytes(StandardCharsets.UTF_8);
        storageService.store(existingKey, new ByteArrayInputStream(payload), payload.length, "text/plain");
        assertThat(storageService.exists(existingKey)).isTrue();
        assertThat(storageService.exists(missingKey)).isFalse();

        UUID wsId = UUID.randomUUID();
        UUID projId = UUID.randomUUID();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(s -> {
            storageCleanupTaskRepository.insertIgnoreConflict(wsId, projId, existingKey, Instant.now());
            storageCleanupTaskRepository.insertIgnoreConflict(wsId, projId, missingKey, Instant.now());
        });

        int completed = storageCleanupWorker.processNextBatch();
        assertThat(completed).isEqualTo(2);
        assertThat(storageService.exists(existingKey)).isFalse();
        assertThat(findTaskByStorageKey(existingKey).orElseThrow().getStatus())
                .isEqualTo(StorageCleanupStatus.COMPLETED);
        assertThat(findTaskByStorageKey(missingKey).orElseThrow().getStatus())
                .isEqualTo(StorageCleanupStatus.COMPLETED);

        // Retry and terminal FAILED with unreachable MinIO (max-attempts = 3)
        String retryKey = "issues/worker-c/" + UUID.randomUUID() + "-retry.txt";
        storageService.store(retryKey, new ByteArrayInputStream(payload), payload.length, "text/plain");
        Instant now = Instant.now();
        tx.executeWithoutResult(s -> storageCleanupTaskRepository.insertIgnoreConflict(wsId, projId, retryKey, now));
        UUID retryTaskId = findTaskByStorageKey(retryKey).orElseThrow().getId();

        try (S3Client unreachableS3 = buildUnreachableS3Client()) {
            AttachmentStorageService unreachableStorage = new MinioAttachmentStorageService(
                    unreachableS3, attachmentProperties, storageCleanupMetrics
            );
            StorageCleanupWorker failingWorker = new StorageCleanupWorker(
                    storageCleanupTaskRepository, unreachableStorage, cleanupProperties, transactionManager, storageCleanupMetrics
            );

            // Attempt 1 -> PENDING
            assertThat(failingWorker.processNextBatch()).isZero();
            StorageCleanupTask after1 = storageCleanupTaskRepository.findById(retryTaskId).orElseThrow();
            assertThat(after1.getStatus()).isEqualTo(StorageCleanupStatus.PENDING);
            assertThat(after1.getAttempts()).isEqualTo(1);

            // Make immediately eligible without waiting for backoff
            jdbcTemplate.update("UPDATE storage_cleanup_tasks SET next_attempt_at = ? WHERE id = ?",
                    java.sql.Timestamp.from(Instant.now().minusSeconds(5)), retryTaskId);
            // Attempt 2 -> PENDING
            assertThat(failingWorker.processNextBatch()).isZero();
            StorageCleanupTask after2 = storageCleanupTaskRepository.findById(retryTaskId).orElseThrow();
            assertThat(after2.getStatus()).isEqualTo(StorageCleanupStatus.PENDING);
            assertThat(after2.getAttempts()).isEqualTo(2);

            jdbcTemplate.update("UPDATE storage_cleanup_tasks SET next_attempt_at = ? WHERE id = ?",
                    java.sql.Timestamp.from(Instant.now().minusSeconds(5)), retryTaskId);
            // Attempt 3 -> terminal FAILED
            assertThat(failingWorker.processNextBatch()).isZero();
            StorageCleanupTask after3 = storageCleanupTaskRepository.findById(retryTaskId).orElseThrow();
            assertThat(after3.getStatus()).isEqualTo(StorageCleanupStatus.FAILED);
            assertThat(after3.getAttempts()).isEqualTo(3);
            assertThat(after3.getLastError()).isNotBlank();
        }

        // Stale claim-token fencing: a stale token cannot complete a PROCESSING task
        String fencedKey = "issues/worker-c/" + UUID.randomUUID() + "-fenced.txt";
        tx.executeWithoutResult(s -> storageCleanupTaskRepository.insertIgnoreConflict(wsId, projId, fencedKey, Instant.now()));
        UUID fencedId = findTaskByStorageKey(fencedKey).orElseThrow().getId();
        List<StorageCleanupTask> claimed = storageCleanupWorker.claimNextBatch("owner-a");
        assertThat(claimed).hasSize(1);
        UUID actualClaimToken = claimed.get(0).getClaimToken();
        UUID staleToken = UUID.randomUUID();

        Integer staleUpdate = tx.execute(s -> storageCleanupTaskRepository.markCompletedIfOwned(fencedId, staleToken, Instant.now()));
        assertThat(staleUpdate).isZero();
        assertThat(storageCleanupTaskRepository.findById(fencedId).orElseThrow().getStatus())
                .isEqualTo(StorageCleanupStatus.PROCESSING);

        Integer validUpdate = tx.execute(s -> storageCleanupTaskRepository.markCompletedIfOwned(fencedId, actualClaimToken, Instant.now()));
        assertThat(validUpdate).isEqualTo(1);
    }

    // -------------------------------------------------------------------------
    // Section D: Upload compensation & REQUIRES_NEW durable fallback
    // -------------------------------------------------------------------------

    @Test
    void sectionD_uploadMetadataFailureWithCompensationFailureCommitsFallbackAndWorkerDeletesRealObject() {
        Fixture fixture = createFixture();
        byte[] content = "upload-then-fail-metadata".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile("file", "comp.txt", "text/plain", content);

        // Real MinIO for store(), controlled failure on delete() to force REQUIRES_NEW fallback
        List<String> storedKeys = new ArrayList<>();
        AttachmentStorageService failOnDeleteStorage = new AttachmentStorageService() {
            @Override
            public void store(String storageKey, InputStream in, long contentLength, String contentType) {
                storedKeys.add(storageKey);
                storageService.store(storageKey, in, contentLength, contentType);
            }

            @Override
            public InputStream download(String storageKey) {
                return storageService.download(storageKey);
            }

            @Override
            public void delete(String storageKey) {
                throw new AttachmentStorageException("Controlled compensation delete failure");
            }

            @Override
            public boolean exists(String storageKey) {
                return storageService.exists(storageKey);
            }

            @Override
            public StoredObjectPage listObjects(String continuationToken, int maxKeys) {
                return storageService.listObjects(continuationToken, maxKeys);
            }
        };

        IssueAttachmentService serviceWithCompensationFailure = new IssueAttachmentService(
                attachmentRepository,
                issueRepository,
                projectRepository,
                userRepository,
                workspaceAuthorizationService,
                attachmentValidationService,
                failOnDeleteStorage,
                issueActivityService,
                outboxEventService,
                storageCleanupTaskRepository,
                transactionManager
        );

        OUTBOX_SAVE_HOOK.set(() -> {
            throw new IllegalStateException("Original metadata persistence failure");
        });

        assertThatThrownBy(() -> serviceWithCompensationFailure.uploadAttachment(
                fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), fixture.admin.getId(), file
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Original metadata persistence failure");

        OUTBOX_SAVE_HOOK.set(null);

        assertThat(storedKeys).hasSize(1);
        String uploadedKey = storedKeys.get(0);
        assertThat(attachmentRepository.findAll()).isEmpty();
        assertThat(storageService.exists(uploadedKey)).isTrue();

        StorageCleanupTask fallbackTask = findTaskByStorageKey(uploadedKey).orElseThrow();
        assertThat(fallbackTask.getStatus()).isEqualTo(StorageCleanupStatus.PENDING);

        // Real worker deletes the real MinIO object
        int completed = storageCleanupWorker.processNextBatch();
        assertThat(completed).isEqualTo(1);
        assertThat(storageService.exists(uploadedKey)).isFalse();
        assertThat(storageCleanupTaskRepository.findById(fallbackTask.getId()).orElseThrow().getStatus())
                .isEqualTo(StorageCleanupStatus.COMPLETED);
    }

    @Test
    void sectionD_uploadMetadataFailureWithSuccessfulRealMinioCompensation() {
        Fixture fixture = createFixture();
        MockMultipartFile file = new MockMultipartFile(
                "file", "sync-comp.txt", "text/plain", "sync-comp-bytes".getBytes(StandardCharsets.UTF_8)
        );

        OUTBOX_SAVE_HOOK.set(() -> {
            throw new IllegalStateException("Metadata DB failure");
        });

        assertThatThrownBy(() -> issueAttachmentService.uploadAttachment(
                fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), fixture.admin.getId(), file
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Metadata DB failure");

        OUTBOX_SAVE_HOOK.set(null);

        assertThat(attachmentRepository.findAll()).isEmpty();
        assertThat(storageCleanupTaskRepository.findAll()).isEmpty();
        assertThat(storageService.listObjects(null, 50).objects()).isEmpty();
    }

    // -------------------------------------------------------------------------
    // Section E: Read-only orphan detection & pagination against real MinIO
    // -------------------------------------------------------------------------

    @Test
    void sectionE_orphanDetectionPaginationReadOnlyAndOutageHandling() throws Exception {
        Fixture fixture = createFixture();
        String adminToken = tokenService.generateAccessToken(fixture.admin);

        // 1 tracked attachment uploaded through the real service
        MockMultipartFile trackedFile = new MockMultipartFile(
                "file", "tracked.txt", "text/plain", "tracked-object".getBytes(StandardCharsets.UTF_8)
        );
        IssueAttachmentResponse tracked = issueAttachmentService.uploadAttachment(
                fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), fixture.admin.getId(), trackedFile
        );
        String trackedKey = attachmentRepository.findById(tracked.id()).orElseThrow().getStorageKey();

        // 3 unmatched orphan objects directly in real MinIO
        List<String> orphanKeys = List.of(
                "issues/orphan/01-" + UUID.randomUUID() + ".txt",
                "issues/orphan/02-" + UUID.randomUUID() + ".txt",
                "issues/orphan/03-" + UUID.randomUUID() + ".txt"
        );
        byte[] orphanBytes = "orphan-data".getBytes(StandardCharsets.UTF_8);
        for (String orphanKey : orphanKeys) {
            storageService.store(orphanKey, new ByteArrayInputStream(orphanBytes), orphanBytes.length, "text/plain");
        }

        // Paginate across real MinIO with maxKeys=2
        Set<String> discoveredOrphans = new HashSet<>();
        String continuationToken = null;
        int pages = 0;
        String finalScanStatus;

        do {
            var req = get("/api/v1/workspaces/" + fixture.workspace.getId() + "/storage-cleanup/orphans")
                    .param("maxKeys", "2")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken);
            if (continuationToken != null) {
                req = req.param("continuationToken", continuationToken);
            }

            MvcResult result = mockMvc.perform(req)
                    .andExpect(status().isOk())
                    .andReturn();

            String json = result.getResponse().getContentAsString();
            JsonNode root = new ObjectMapper().readTree(json);
            finalScanStatus = root.get("scanStatus").asText();
            for (var node : root.get("orphans")) {
                discoveredOrphans.add(node.get("storageKey").asText());
            }
            continuationToken = root.get("nextContinuationToken").isNull() ? null : root.get("nextContinuationToken").asText();
            pages++;
            if (pages == 1) {
                assertThat(finalScanStatus).isEqualTo("INCOMPLETE_TRUNCATED");
                assertThat(continuationToken).isNotBlank();
            }
        } while (continuationToken != null && pages < 10);

        assertThat(pages).isGreaterThanOrEqualTo(2);
        assertThat(finalScanStatus).isEqualTo("COMPLETED");
        assertThat(discoveredOrphans).containsExactlyInAnyOrderElementsOf(orphanKeys);
        assertThat(discoveredOrphans).doesNotContain(trackedKey);

        // Scan must be strictly read-only
        assertThat(storageCleanupTaskRepository.findAll()).isEmpty();
        assertThat(storageService.exists(trackedKey)).isTrue();
        for (String orphanKey : orphanKeys) {
            assertThat(storageService.exists(orphanKey)).isTrue();
        }

        // MinIO outage produces error/503, never false orphan success
        try (S3Client unreachableS3 = buildUnreachableS3Client()) {
            AttachmentStorageService unreachableStorage = new MinioAttachmentStorageService(
                    unreachableS3, attachmentProperties, storageCleanupMetrics
            );
            StorageOrphanScanService outageScanService = new StorageOrphanScanService(
                    unreachableStorage, attachmentRepository, storageCleanupTaskRepository, workspaceAuthorizationService
            );
            assertThatThrownBy(() -> outageScanService.scanOrphans(
                    fixture.workspace.getId(), fixture.admin.getId(), null, 50
            )).isInstanceOf(AttachmentStorageException.class);
        }
    }

    // -------------------------------------------------------------------------
    // Section F: Retention behavior
    // -------------------------------------------------------------------------

    @Test
    void sectionF_retentionPurgesOnlyExpiredCompletedAndFailedTasks() {
        Instant now = Instant.now();
        UUID expiredCompleted = insertTask("issues/ret/exp-comp.txt", StorageCleanupStatus.COMPLETED, now.minus(40, ChronoUnit.DAYS), now.minus(40, ChronoUnit.DAYS));
        UUID freshCompleted = insertTask("issues/ret/fresh-comp.txt", StorageCleanupStatus.COMPLETED, now.minus(5, ChronoUnit.DAYS), now.minus(5, ChronoUnit.DAYS));
        UUID expiredFailed = insertTask("issues/ret/exp-fail.txt", StorageCleanupStatus.FAILED, now.minus(100, ChronoUnit.DAYS), null);
        UUID freshFailed = insertTask("issues/ret/fresh-fail.txt", StorageCleanupStatus.FAILED, now.minus(10, ChronoUnit.DAYS), null);
        UUID oldPending = insertTask("issues/ret/old-pend.txt", StorageCleanupStatus.PENDING, now.minus(120, ChronoUnit.DAYS), null);
        UUID oldProcessing = insertTask("issues/ret/old-proc.txt", StorageCleanupStatus.PROCESSING, now.minus(120, ChronoUnit.DAYS), null);

        // retention-batch-size=2, so 1st run purges expiredCompleted & expiredFailed (1 each or batch)
        int purged = storageCleanupRetentionJob.purgeExpiredTasks();
        assertThat(purged).isEqualTo(2);

        assertThat(storageCleanupTaskRepository.findById(expiredCompleted)).isEmpty();
        assertThat(storageCleanupTaskRepository.findById(expiredFailed)).isEmpty();
        assertThat(storageCleanupTaskRepository.findById(freshCompleted)).isPresent();
        assertThat(storageCleanupTaskRepository.findById(freshFailed)).isPresent();
        assertThat(storageCleanupTaskRepository.findById(oldPending)).isPresent();
        assertThat(storageCleanupTaskRepository.findById(oldProcessing)).isPresent();
    }

    // -------------------------------------------------------------------------
    // Section 4: Concurrency Verification with Real MinIO
    // -------------------------------------------------------------------------

    @Test
    void concurrency_realMinioUploadRacingWithIssueDeletionPreservesStorageIntegrity() throws Exception {
        Fixture fixture = createFixture();
        MockMultipartFile file = new MockMultipartFile(
                "file", "race.txt", "text/plain", "concurrent-real-minio".getBytes(StandardCharsets.UTF_8)
        );

        CountDownLatch deletionAcquiredProjectLock = new CountDownLatch(1);
        CountDownLatch releaseDeletion = new CountDownLatch(1);

        PROJECT_LOCK_HOOK.set(() -> {
            // Pause the deletion thread after it acquires the project FOR UPDATE lock
            if (deletionAcquiredProjectLock.getCount() > 0) {
                deletionAcquiredProjectLock.countDown();
                try {
                    releaseDeletion.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        });

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> deleteFuture = executor.submit(() ->
                    issueService.deleteIssue(fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), fixture.admin.getId())
            );
            assertThat(deletionAcquiredProjectLock.await(10, TimeUnit.SECONDS)).isTrue();

            // Upload runs while deletion holds the project lock: it stores the real object in MinIO,
            // then blocks on findByIdAndWorkspaceIdForUpdate until deletion commits.
            Future<IssueAttachmentResponse> uploadFuture = executor.submit(() ->
                    issueAttachmentService.uploadAttachment(
                            fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), fixture.admin.getId(), file
                    )
            );

            // Give upload thread time to finish real MinIO putObject and reach the project row lock
            Thread.sleep(250);
            releaseDeletion.countDown();

            deleteFuture.get(10, TimeUnit.SECONDS);
            assertThatThrownBy(() -> uploadFuture.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(IssueNotFoundException.class);
        } finally {
            executor.shutdownNow();
            PROJECT_LOCK_HOOK.set(null);
        }

        // Storage-integrity invariant: zero orphan objects in MinIO, zero attachment rows, zero cleanup tasks
        assertThat(attachmentRepository.findAll()).isEmpty();
        assertThat(storageService.listObjects(null, 50).objects()).isEmpty();
    }

    @Test
    void concurrency_concurrentWorkersAndStaleRecoveryWithRealMinio() throws Exception {
        String key = "issues/conc/" + UUID.randomUUID() + "-shared.txt";
        byte[] payload = "concurrent-worker-real".getBytes(StandardCharsets.UTF_8);
        storageService.store(key, new ByteArrayInputStream(payload), payload.length, "text/plain");

        new TransactionTemplate(transactionManager).executeWithoutResult(s ->
                storageCleanupTaskRepository.insertIgnoreConflict(UUID.randomUUID(), UUID.randomUUID(), key, Instant.now())
        );
        UUID taskId = findTaskByStorageKey(key).orElseThrow().getId();

        // Simulate stale PROCESSING task abandoned > lockTimeoutSeconds (30s)
        jdbcTemplate.update(
                "UPDATE storage_cleanup_tasks SET status = 'PROCESSING', locked_by = 'dead-worker', claim_token = ?, locked_at = ? WHERE id = ?",
                UUID.randomUUID(),
                java.sql.Timestamp.from(Instant.now().minusSeconds(120)),
                taskId
        );

        int recovered = storageCleanupWorker.recoverAbandonedProcessingTasks();
        assertThat(recovered).isEqualTo(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        try {
            Future<Integer> w1 = executor.submit(() -> {
                startLatch.await(5, TimeUnit.SECONDS);
                return storageCleanupWorker.processNextBatch();
            });
            Future<Integer> w2 = executor.submit(() -> {
                startLatch.await(5, TimeUnit.SECONDS);
                return storageCleanupWorker.processNextBatch();
            });
            startLatch.countDown();

            int totalCompleted = w1.get(10, TimeUnit.SECONDS) + w2.get(10, TimeUnit.SECONDS);
            assertThat(totalCompleted).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }

        assertThat(storageService.exists(key)).isFalse();
        assertThat(storageCleanupTaskRepository.findById(taskId).orElseThrow().getStatus())
                .isEqualTo(StorageCleanupStatus.COMPLETED);
    }

    @Test
    void concurrency_concurrentReconciliationIsIdempotentWithRealMinio() throws Exception {
        Fixture fixture = createFixture();
        MockMultipartFile file = new MockMultipartFile(
                "file", "conc-rec.txt", "text/plain", "conc-reconcile".getBytes(StandardCharsets.UTF_8)
        );
        IssueAttachmentResponse uploaded = issueAttachmentService.uploadAttachment(
                fixture.workspace.getId(), fixture.project.getId(), fixture.issue.getId(), fixture.admin.getId(), file
        );
        IssueAttachment attachment = attachmentRepository.findById(uploaded.id()).orElseThrow();
        attachment.setStatus(AttachmentStatus.PENDING_DELETION);
        attachmentRepository.saveAndFlush(attachment);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        try {
            Future<Boolean> r1 = executor.submit(() -> {
                startLatch.await(5, TimeUnit.SECONDS);
                return pendingDeletionReconciler.reconcileSingle(uploaded.id());
            });
            Future<Boolean> r2 = executor.submit(() -> {
                startLatch.await(5, TimeUnit.SECONDS);
                return pendingDeletionReconciler.reconcileSingle(uploaded.id());
            });
            startLatch.countDown();

            int wins = (r1.get(10, TimeUnit.SECONDS) ? 1 : 0) + (r2.get(10, TimeUnit.SECONDS) ? 1 : 0);
            assertThat(wins).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }

        assertThat(attachmentRepository.findById(uploaded.id())).isEmpty();
        assertThat(storageCleanupWorker.processNextBatch()).isEqualTo(1);
        assertThat(storageService.exists(attachment.getStorageKey())).isFalse();

        Integer deletedActivities = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM issue_activities WHERE issue_id = ? AND activity_type = ?",
                Integer.class,
                fixture.issue.getId(),
                IssueActivityType.ATTACHMENT_DELETED.name()
        );
        assertThat(deletedActivities).isEqualTo(1);

        assertThat(outboxEventRepository.findAll().stream()
                .filter(e -> DomainEventTypes.ISSUE_ATTACHMENT_DELETED.equals(e.getEventType()))
                .count()).isEqualTo(1);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private S3Client buildUnreachableS3Client() {
        return S3Client.builder()
                .endpointOverride(URI.create("http://127.0.0.1:19099"))
                .region(Region.of(attachmentProperties.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create("unused", "unused")
                ))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .overrideConfiguration(ClientOverrideConfiguration.builder()
                        .apiCallTimeout(Duration.ofMillis(1000))
                        .apiCallAttemptTimeout(Duration.ofMillis(400))
                        .build())
                .build();
    }

    private java.util.Optional<StorageCleanupTask> findTaskByStorageKey(String storageKey) {
        return storageCleanupTaskRepository.findAll().stream()
                .filter(task -> storageKey.equals(task.getStorageKey()))
                .findFirst();
    }

    private UUID insertTask(String storageKey, StorageCleanupStatus status, Instant createdAt, Instant completedAt) {
        StorageCleanupTask task = new StorageCleanupTask(UUID.randomUUID(), UUID.randomUUID(), storageKey);
        task.setStatus(status);
        task.setAttempts(1);
        task.setCompletedAt(completedAt);
        StorageCleanupTask saved = storageCleanupTaskRepository.saveAndFlush(task);
        jdbcTemplate.update(
                "UPDATE storage_cleanup_tasks SET created_at = ? WHERE id = ?",
                java.sql.Timestamp.from(createdAt),
                saved.getId()
        );
        return saved.getId();
    }

    private Fixture createFixture() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User admin = userRepository.save(new User(
                "minio-admin-" + suffix + "@devpulse.local",
                "MinIO Admin",
                "hashed-password"
        ));
        Workspace workspace = workspaceRepository.save(new Workspace(
                "MinIO Workspace " + suffix,
                "minio-ws-" + suffix,
                null,
                admin
        ));
        workspaceMemberRepository.save(new WorkspaceMember(workspace, admin, WorkspaceRole.ADMIN));
        Project project = projectRepository.save(new Project(
                workspace,
                "MinIO Project " + suffix,
                "MNP" + suffix.substring(0, 3).toUpperCase(),
                "Real MinIO verification project",
                ProjectStatus.ACTIVE,
                admin
        ));
        Issue issue = issueRepository.save(new Issue(
                project,
                "MNP-1",
                "Real MinIO issue",
                "Issue for real MinIO storage tests",
                IssueType.TASK,
                IssueStatus.TODO,
                IssuePriority.MEDIUM,
                admin,
                null,
                null
        ));
        return new Fixture(admin, workspace, project, issue);
    }

    private void emptyTestBucket() {
        String token = null;
        do {
            ListObjectsV2Request.Builder req = ListObjectsV2Request.builder().bucket(TEST_BUCKET);
            if (token != null) {
                req.continuationToken(token);
            }
            ListObjectsV2Response resp = s3Client.listObjectsV2(req.build());
            for (S3Object obj : resp.contents()) {
                s3Client.deleteObject(DeleteObjectRequest.builder()
                        .bucket(TEST_BUCKET)
                        .key(obj.key())
                        .build());
            }
            token = Boolean.TRUE.equals(resp.isTruncated()) ? resp.nextContinuationToken() : null;
        } while (token != null);
    }

    private void cleanDatabase() {
        jdbcTemplate.execute("DELETE FROM storage_cleanup_tasks");
        jdbcTemplate.execute("DELETE FROM issue_attachments");
        jdbcTemplate.execute("DELETE FROM issue_activities");
        jdbcTemplate.execute("DELETE FROM outbox_events");
        jdbcTemplate.execute("DELETE FROM issues");
        jdbcTemplate.execute("DELETE FROM projects");
        jdbcTemplate.execute("DELETE FROM workspace_members");
        jdbcTemplate.execute("DELETE FROM workspaces");
        jdbcTemplate.execute("DELETE FROM users");
    }

    private record Fixture(User admin, Workspace workspace, Project project, Issue issue) {
    }
}
