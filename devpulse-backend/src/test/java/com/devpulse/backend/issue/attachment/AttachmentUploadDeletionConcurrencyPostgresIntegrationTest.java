package com.devpulse.backend.issue.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupTask;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService;
import com.devpulse.backend.issue.attachment.service.IssueAttachmentService;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.entity.IssuePriority;
import com.devpulse.backend.issue.entity.IssueStatus;
import com.devpulse.backend.issue.entity.IssueType;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueNotFoundException;
import com.devpulse.backend.issue.service.IssueService;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.project.service.ProjectService;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.repository.WorkspaceMemberRepository;
import com.devpulse.backend.workspace.repository.WorkspaceRepository;
import com.devpulse.backend.workspace.service.WorkspaceService;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
class AttachmentUploadDeletionConcurrencyPostgresIntegrationTest {

    private static final AtomicReference<Runnable> ATTACHMENT_SAVE_HOOK = new AtomicReference<>();
    private static final AtomicReference<Runnable> OUTBOX_SAVE_HOOK = new AtomicReference<>();

    @TestConfiguration
    static class ConcurrencyHookConfig {
        @Bean
        static BeanPostProcessor repositoryConcurrencyHookPostProcessor() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
                    if (bean instanceof IssueAttachmentRepository repo) {
                        return Proxy.newProxyInstance(
                                IssueAttachmentRepository.class.getClassLoader(),
                                new Class<?>[]{IssueAttachmentRepository.class},
                                (proxy, method, args) -> {
                                    Object result = invokeTarget(repo, method, args);
                                    if ("saveAndFlush".equals(method.getName())) {
                                        Runnable hook = ATTACHMENT_SAVE_HOOK.get();
                                        if (hook != null) {
                                            hook.run();
                                        }
                                    }
                                    return result;
                                }
                        );
                    }
                    if (bean instanceof OutboxEventRepository repo) {
                        return Proxy.newProxyInstance(
                                OutboxEventRepository.class.getClassLoader(),
                                new Class<?>[]{OutboxEventRepository.class},
                                (proxy, method, args) -> {
                                    Object result = invokeTarget(repo, method, args);
                                    if ("save".equals(method.getName())) {
                                        Runnable hook = OUTBOX_SAVE_HOOK.get();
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

    @MockitoBean
    private S3Client s3Client;

    @MockitoBean
    private AttachmentStorageService storageService;

    @Autowired
    private IssueAttachmentRepository issueAttachmentRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private StorageCleanupTaskRepository taskRepository;

    @Autowired
    private IssueAttachmentService attachmentService;

    @Autowired
    private IssueService issueService;

    @Autowired
    private ProjectService projectService;

    @Autowired
    private WorkspaceService workspaceService;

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

    private User admin;
    private Workspace workspace;
    private Project project;
    private Issue issue;

    @BeforeEach
    void setUp() {
        ATTACHMENT_SAVE_HOOK.set(null);
        OUTBOX_SAVE_HOOK.set(null);
        reset(storageService);
        jdbcTemplate.execute(
                "TRUNCATE TABLE storage_cleanup_tasks, outbox_events, issue_activities, issue_attachments, issues, projects, workspace_members, workspaces, users CASCADE"
        );

        admin = userRepository.saveAndFlush(new User("Admin", "conc-admin@devpulse.local", "hash"));
        workspace = workspaceRepository.saveAndFlush(new Workspace("Conc WS", "conc-ws", null, admin));
        workspaceMemberRepository.saveAndFlush(new WorkspaceMember(workspace, admin, WorkspaceRole.ADMIN));
        project = projectRepository.saveAndFlush(
                new Project(workspace, "Conc Proj", "CP1", null, ProjectStatus.ACTIVE, admin)
        );
        issue = issueRepository.saveAndFlush(new Issue(
                project, "CP1-1", "Concurrent issue", null,
                IssueType.TASK, IssueStatus.TODO, IssuePriority.MEDIUM, admin, null, null
        ));
    }

    @AfterEach
    void tearDown() {
        ATTACHMENT_SAVE_HOOK.set(null);
        OUTBOX_SAVE_HOOK.set(null);
        reset(storageService);
        jdbcTemplate.execute(
                "TRUNCATE TABLE storage_cleanup_tasks, outbox_events, issue_activities, issue_attachments, issues, projects, workspace_members, workspaces, users CASCADE"
        );
    }

    @Test
    void uploadFirstThenIssueDeletionWaitsAndSchedulesCleanupTask() throws Exception {
        runUploadFirstThenDeleteTest(() ->
                issueService.deleteIssue(workspace.getId(), project.getId(), issue.getId(), admin.getId())
        );
        assertThat(issueRepository.findById(issue.getId())).isEmpty();
    }

    @Test
    void issueDeletionFirstThenUploadWaitsFailsRevalidationAndCompensatesMinio() throws Exception {
        runDeleteFirstThenUploadTest(
                () -> issueService.deleteIssue(workspace.getId(), project.getId(), issue.getId(), admin.getId()),
                IssueNotFoundException.class
        );
        assertThat(issueRepository.findById(issue.getId())).isEmpty();
    }

    @Test
    void uploadFirstThenProjectDeletionWaitsAndSchedulesCleanupTask() throws Exception {
        runUploadFirstThenDeleteTest(() ->
                projectService.deleteProject(workspace.getId(), project.getId(), admin.getId())
        );
        assertThat(projectRepository.findById(project.getId())).isEmpty();
    }

    @Test
    void projectDeletionFirstThenUploadWaitsFailsRevalidationAndCompensatesMinio() throws Exception {
        runDeleteFirstThenUploadTest(
                () -> projectService.deleteProject(workspace.getId(), project.getId(), admin.getId()),
                ProjectNotFoundException.class
        );
        assertThat(projectRepository.findById(project.getId())).isEmpty();
    }

    @Test
    void uploadFirstThenWorkspaceDeletionWaitsAndSchedulesCleanupTask() throws Exception {
        runUploadFirstThenDeleteTest(() ->
                workspaceService.deleteWorkspace(workspace.getId(), admin.getId())
        );
        assertThat(workspaceRepository.findById(workspace.getId())).isEmpty();
    }

    @Test
    void workspaceDeletionFirstThenUploadWaitsFailsRevalidationAndCompensatesMinio() throws Exception {
        runDeleteFirstThenUploadTest(
                () -> workspaceService.deleteWorkspace(workspace.getId(), admin.getId()),
                ProjectNotFoundException.class
        );
        assertThat(workspaceRepository.findById(workspace.getId())).isEmpty();
    }

    @Test
    void twoConcurrentUploadsRacingWithProjectDeletionLeaveZeroUnaccountedStorageKeys() throws Exception {
        Set<String> storedKeys = ConcurrentHashMap.newKeySet();
        Set<String> compensatedKeys = ConcurrentHashMap.newKeySet();
        CountDownLatch bothStoredInMinio = new CountDownLatch(2);

        doAnswer(inv -> {
            storedKeys.add(inv.getArgument(0, String.class));
            bothStoredInMinio.countDown();
            return null;
        }).when(storageService).store(anyString(), any(InputStream.class), anyLong(), anyString());

        doAnswer(inv -> {
            compensatedKeys.add(inv.getArgument(0, String.class));
            return null;
        }).when(storageService).delete(anyString());

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<?> upload1 = pool.submit(() -> attachmentService.uploadAttachment(
                    workspace.getId(), project.getId(), issue.getId(), admin.getId(), textFile("u1.txt")
            ));
            Future<?> upload2 = pool.submit(() -> attachmentService.uploadAttachment(
                    workspace.getId(), project.getId(), issue.getId(), admin.getId(), textFile("u2.txt")
            ));

            assertThat(bothStoredInMinio.await(5, TimeUnit.SECONDS)).isTrue();
            Future<?> deleteFuture = pool.submit(() ->
                    projectService.deleteProject(workspace.getId(), project.getId(), admin.getId())
            );

            deleteFuture.get(10, TimeUnit.SECONDS);
            awaitOutcomeIgnoringExpectedDeletionFailure(upload1);
            awaitOutcomeIgnoringExpectedDeletionFailure(upload2);

            assertThat(storedKeys).hasSize(2);
            assertThat(projectRepository.findById(project.getId())).isEmpty();
            assertThat(issueAttachmentRepository.findAll()).isEmpty();

            List<String> queuedKeys = taskRepository.findAll().stream()
                    .map(StorageCleanupTask::getStorageKey)
                    .toList();
            for (String key : storedKeys) {
                boolean accountedFor = queuedKeys.contains(key) || compensatedKeys.contains(key);
                assertThat(accountedFor)
                        .as("Storage key %s must have either a cleanup task or synchronous compensation", key)
                        .isTrue();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private void runUploadFirstThenDeleteTest(Runnable deleteAction) throws Exception {
        AtomicReference<String> storedKey = new AtomicReference<>();
        CountDownLatch uploadHoldingLock = new CountDownLatch(1);
        CountDownLatch allowUploadCommit = new CountDownLatch(1);

        doAnswer(inv -> {
            storedKey.set(inv.getArgument(0, String.class));
            return null;
        }).when(storageService).store(anyString(), any(InputStream.class), anyLong(), anyString());

        ATTACHMENT_SAVE_HOOK.set(() -> {
            uploadHoldingLock.countDown();
            try {
                assertThat(allowUploadCommit.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(ex);
            }
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> uploadFuture = pool.submit(() -> attachmentService.uploadAttachment(
                    workspace.getId(), project.getId(), issue.getId(), admin.getId(), textFile("first.txt")
            ));

            assertThat(uploadHoldingLock.await(5, TimeUnit.SECONDS)).isTrue();
            Future<?> deleteFuture = pool.submit(deleteAction);

            allowUploadCommit.countDown();
            uploadFuture.get(10, TimeUnit.SECONDS);
            deleteFuture.get(10, TimeUnit.SECONDS);

            assertThat(storedKey.get()).isNotBlank();
            assertThat(issueAttachmentRepository.findAll()).isEmpty();
            List<StorageCleanupTask> tasks = taskRepository.findAll();
            assertThat(tasks).hasSize(1);
            assertThat(tasks.getFirst().getStorageKey()).isEqualTo(storedKey.get());
            assertThat(tasks.getFirst().getStatus()).isEqualTo(StorageCleanupStatus.PENDING);
        } finally {
            ATTACHMENT_SAVE_HOOK.set(null);
            pool.shutdownNow();
        }
    }

    private void runDeleteFirstThenUploadTest(
            Runnable deleteAction,
            Class<? extends Throwable> expectedUploadException
    ) throws Exception {
        AtomicReference<String> storedKey = new AtomicReference<>();
        CountDownLatch deleteHoldingLock = new CountDownLatch(1);
        CountDownLatch uploadStoredInMinio = new CountDownLatch(1);
        CountDownLatch allowDeleteCommit = new CountDownLatch(1);

        OUTBOX_SAVE_HOOK.set(() -> {
            deleteHoldingLock.countDown();
            try {
                assertThat(allowDeleteCommit.await(5, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(ex);
            }
        });

        doAnswer(inv -> {
            storedKey.set(inv.getArgument(0, String.class));
            uploadStoredInMinio.countDown();
            return null;
        }).when(storageService).store(anyString(), any(InputStream.class), anyLong(), anyString());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> deleteFuture = pool.submit(deleteAction);
            assertThat(deleteHoldingLock.await(5, TimeUnit.SECONDS)).isTrue();

            Future<?> uploadFuture = pool.submit(() -> attachmentService.uploadAttachment(
                    workspace.getId(), project.getId(), issue.getId(), admin.getId(), textFile("late.txt")
            ));
            assertThat(uploadStoredInMinio.await(5, TimeUnit.SECONDS)).isTrue();

            allowDeleteCommit.countDown();
            deleteFuture.get(10, TimeUnit.SECONDS);

            try {
                uploadFuture.get(10, TimeUnit.SECONDS);
                throw new AssertionError("Expected upload to fail after parent deletion");
            } catch (ExecutionException ex) {
                assertThat(ex.getCause()).isInstanceOf(expectedUploadException);
            }

            assertThat(storedKey.get()).isNotBlank();
            assertThat(issueAttachmentRepository.findAll()).isEmpty();
            Integer uploadActivities = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM issue_activities WHERE activity_type = 'ATTACHMENT_ADDED'",
                    Integer.class
            );
            assertThat(uploadActivities).isZero();
            assertThat(outboxEventRepository.findByEventTypeOrderByCreatedAtAsc(DomainEventTypes.ISSUE_ATTACHMENT_ADDED))
                    .isEmpty();
            assertThat(taskRepository.findAll()).isEmpty();
            verify(storageService).delete(storedKey.get());
        } finally {
            OUTBOX_SAVE_HOOK.set(null);
            pool.shutdownNow();
        }
    }

    private static void awaitOutcomeIgnoringExpectedDeletionFailure(Future<?> future) throws Exception {
        try {
            future.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
            assertThat(ex.getCause()).isInstanceOf(ProjectNotFoundException.class);
        }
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
