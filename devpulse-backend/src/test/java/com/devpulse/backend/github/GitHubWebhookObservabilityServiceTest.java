package com.devpulse.backend.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.github.config.GitHubProperties;
import com.devpulse.backend.github.dto.GitHubWebhookHealthResponse;
import com.devpulse.backend.github.dto.GitHubWebhookRetryResponse;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import com.devpulse.backend.github.entity.GitHubWebhookDelivery;
import com.devpulse.backend.github.entity.GitHubWebhookRetryHistory;
import com.devpulse.backend.github.entity.GitHubWebhookRetryOutcome;
import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import com.devpulse.backend.github.exception.GitHubWebhookDeliveryConflictException;
import com.devpulse.backend.github.exception.GitHubWebhookDeliveryNotFoundException;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.github.repository.GitHubWebhookDeliveryRepository;
import com.devpulse.backend.github.repository.GitHubWebhookRetryHistoryRepository;
import com.devpulse.backend.github.service.GitHubWebhookObservabilityService;
import com.devpulse.backend.github.service.GitHubWebhookService;
import com.devpulse.backend.github.service.GitHubWebhookWorker;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.Workspace;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.service.InsufficientWorkspaceRoleException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;

class GitHubWebhookObservabilityServiceTest {

    private GitHubRepositoryConnectionRepository connectionRepository;
    private GitHubWebhookDeliveryRepository deliveryRepository;
    private GitHubWebhookRetryHistoryRepository retryHistoryRepository;
    private ProjectRepository projectRepository;
    private WorkspaceAuthorizationService authorizationService;
    private GitHubWebhookObservabilityService service;

    private UUID workspaceId;
    private UUID projectId;
    private UUID adminUserId;
    private UUID maintainerUserId;
    private UUID memberUserId;
    private User adminUser;
    private Workspace workspace;
    private Project project;
    private GitHubRepositoryConnection connection;

    @BeforeEach
    void setUp() throws Exception {
        connectionRepository = mock(GitHubRepositoryConnectionRepository.class);
        deliveryRepository = mock(GitHubWebhookDeliveryRepository.class);
        retryHistoryRepository = mock(GitHubWebhookRetryHistoryRepository.class);
        projectRepository = mock(ProjectRepository.class);
        authorizationService = mock(WorkspaceAuthorizationService.class);

        service = new GitHubWebhookObservabilityService(
                connectionRepository,
                deliveryRepository,
                retryHistoryRepository,
                projectRepository,
                authorizationService
        );

        workspaceId = UUID.randomUUID();
        projectId = UUID.randomUUID();
        adminUserId = UUID.randomUUID();
        maintainerUserId = UUID.randomUUID();
        memberUserId = UUID.randomUUID();

        adminUser = new User("Admin", "admin@devpulse.local", "hashed");
        setField(adminUser, "id", adminUserId);
        User maintainerUser = new User("Maintainer", "maint@devpulse.local", "hashed");
        setField(maintainerUser, "id", maintainerUserId);

        workspace = new Workspace("QA Workspace", "qa-ws", null, adminUser);
        setField(workspace, "id", workspaceId);
        project = new Project(workspace, "Core", "CORE", null, ProjectStatus.ACTIVE, adminUser);
        setField(project, "id", projectId);

        connection = new GitHubRepositoryConnection(
                project,
                123456L,
                "devpulse",
                "core-api",
                "devpulse/core-api",
                "https://github.com/devpulse/core-api",
                "main",
                null
        );

        when(authorizationService.requireRole(workspaceId, adminUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER))
                .thenReturn(new WorkspaceMember(workspace, adminUser, WorkspaceRole.ADMIN));
        when(authorizationService.requireRole(workspaceId, maintainerUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER))
                .thenReturn(new WorkspaceMember(workspace, maintainerUser, WorkspaceRole.MAINTAINER));
        when(authorizationService.requireRole(workspaceId, memberUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER))
                .thenThrow(new InsufficientWorkspaceRoleException("Insufficient role"));
        when(projectRepository.findByIdAndWorkspaceId(projectId, workspaceId))
                .thenReturn(Optional.of(project));
        when(connectionRepository.findByProjectId(projectId))
                .thenReturn(Optional.of(connection));
    }

    @Test
    void adminAndMaintainerCanInspectRepositoryScopedWebhookHealth() throws Exception {
        Instant received = Instant.parse("2026-12-12T10:00:00Z");
        Instant processed = Instant.parse("2026-12-12T10:01:00Z");
        Instant failedAt = Instant.parse("2026-12-12T10:02:00Z");

        when(deliveryRepository.countByStatusForRepository(123456L)).thenReturn(List.of(
                new Object[]{WebhookDeliveryStatus.PROCESSED, 4L},
                new Object[]{WebhookDeliveryStatus.FAILED, 1L}
        ));
        when(deliveryRepository.findTimestampsForRepository(123456L))
                .thenReturn(Collections.singletonList(new Object[]{received, processed}));

        GitHubWebhookDelivery failed = new GitHubWebhookDelivery(
                "deliv-fail-1", "push", 123456L, Map.of("secret", "should-not-leak")
        );
        UUID deliveryId = UUID.randomUUID();
        setField(failed, "id", deliveryId);
        setField(failed, "receivedAt", received);
        failed.setStatus(WebhookDeliveryStatus.FAILED);
        failed.setAttempts(5);
        failed.setLastError("Transient DB error");
        failed.setLastFailedAt(failedAt);

        when(deliveryRepository.findRecentFailedDeliveries(123456L, PageRequest.of(0, 10)))
                .thenReturn(List.of(failed));

        GitHubWebhookHealthResponse adminRes = service.getWebhookHealth(workspaceId, projectId, adminUserId);
        GitHubWebhookHealthResponse maintRes = service.getWebhookHealth(workspaceId, projectId, maintainerUserId);

        assertThat(adminRes.connected()).isTrue();
        assertThat(adminRes.totalDeliveries()).isEqualTo(5L);
        assertThat(adminRes.countsByStatus().get("PROCESSED")).isEqualTo(4L);
        assertThat(adminRes.countsByStatus().get("FAILED")).isEqualTo(1L);
        assertThat(adminRes.lastReceivedAt()).isEqualTo(received);
        assertThat(adminRes.lastProcessedAt()).isEqualTo(processed);
        assertThat(adminRes.recentFailures()).hasSize(1);
        assertThat(adminRes.recentFailures().get(0).githubDeliveryId()).isEqualTo("deliv-fail-1");
        assertThat(adminRes.recentFailures().get(0).lastFailedAt()).isEqualTo(failedAt);
        assertThat(maintRes.totalDeliveries()).isEqualTo(5L);
    }

    @Test
    void memberAndCrossWorkspaceRequestsAreRejected() {
        assertThatThrownBy(() -> service.getWebhookHealth(workspaceId, projectId, memberUserId))
                .isInstanceOf(InsufficientWorkspaceRoleException.class);

        UUID otherWs = UUID.randomUUID();
        when(authorizationService.requireRole(otherWs, adminUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER))
                .thenReturn(mock(WorkspaceMember.class));
        when(projectRepository.findByIdAndWorkspaceId(projectId, otherWs))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getWebhookHealth(otherWs, projectId, adminUserId))
                .isInstanceOf(ProjectNotFoundException.class);
    }

    @Test
    void returnsDisconnectedHealthWhenRepositoryIsNotConnected() {
        when(connectionRepository.findByProjectId(projectId)).thenReturn(Optional.empty());

        GitHubWebhookHealthResponse res = service.getWebhookHealth(workspaceId, projectId, adminUserId);

        assertThat(res.connected()).isFalse();
        assertThat(res.totalDeliveries()).isZero();
        assertThat(res.recentFailures()).isEmpty();
    }

    @Test
    void retryRejectsNonFailedStatesAndOtherRepositoryDeliveries() throws Exception {
        UUID otherRepoDeliveryId = UUID.randomUUID();
        GitHubWebhookDelivery otherRepoDelivery = new GitHubWebhookDelivery(
                "deliv-other", "push", 999999L, Map.of()
        );
        setField(otherRepoDelivery, "id", otherRepoDeliveryId);
        when(deliveryRepository.findByIdForUpdate(otherRepoDeliveryId))
                .thenReturn(Optional.of(otherRepoDelivery));

        assertThatThrownBy(() -> service.retryFailedDelivery(workspaceId, projectId, otherRepoDeliveryId, adminUserId))
                .isInstanceOf(GitHubWebhookDeliveryNotFoundException.class);

        for (WebhookDeliveryStatus nonFailed : List.of(
                WebhookDeliveryStatus.RECEIVED,
                WebhookDeliveryStatus.PROCESSING,
                WebhookDeliveryStatus.PROCESSED
        )) {
            UUID id = UUID.randomUUID();
            GitHubWebhookDelivery delivery = new GitHubWebhookDelivery("deliv-" + nonFailed, "push", 123456L, Map.of());
            setField(delivery, "id", id);
            delivery.setStatus(nonFailed);
            when(deliveryRepository.findByIdForUpdate(id)).thenReturn(Optional.of(delivery));

            assertThatThrownBy(() -> service.retryFailedDelivery(workspaceId, projectId, id, adminUserId))
                    .isInstanceOf(GitHubWebhookDeliveryConflictException.class);
        }
        verify(retryHistoryRepository, never()).saveAndFlush(any());
    }

    @Test
    void retryFailedDeliveryPreservesAttemptsRecordsAuditHistoryAndRequeues() throws Exception {
        UUID deliveryId = UUID.randomUUID();
        GitHubWebhookDelivery failed = new GitHubWebhookDelivery("deliv-failed", "push", 123456L, Map.of());
        setField(failed, "id", deliveryId);
        failed.setStatus(WebhookDeliveryStatus.FAILED);
        failed.setAttempts(5);
        failed.setLastError("Original error");

        when(deliveryRepository.findByIdForUpdate(deliveryId)).thenReturn(Optional.of(failed));
        when(retryHistoryRepository.saveAndFlush(any())).thenAnswer(inv -> {
            GitHubWebhookRetryHistory h = inv.getArgument(0);
            setField(h, "id", UUID.randomUUID());
            setField(h, "requestedAt", Instant.now());
            return h;
        });

        GitHubWebhookRetryResponse res =
                service.retryFailedDelivery(workspaceId, projectId, deliveryId, adminUserId);

        assertThat(res.status()).isEqualTo(WebhookDeliveryStatus.RECEIVED);
        assertThat(res.previousAttempts()).isEqualTo(5);
        assertThat(failed.getAttempts()).isEqualTo(5);
        assertThat(failed.getLastError()).isEqualTo("Original error");

        ArgumentCaptor<GitHubWebhookRetryHistory> captor = ArgumentCaptor.forClass(GitHubWebhookRetryHistory.class);
        verify(retryHistoryRepository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getPreviousAttempts()).isEqualTo(5);
        assertThat(captor.getValue().getPreviousLastError()).isEqualTo("Original error");
        assertThat(captor.getValue().getOutcome()).isEqualTo(GitHubWebhookRetryOutcome.QUEUED);
    }

    @Test
    void workerCompletesQueuedRetryHistoryOnFailure() throws Exception {
        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return mock(TransactionStatus.class);
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };
        GitHubProperties props = new GitHubProperties();
        GitHubWebhookWorker worker = new GitHubWebhookWorker(
                deliveryRepository,
                retryHistoryRepository,
                mock(GitHubWebhookService.class),
                props,
                txManager
        );

        UUID deliveryId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();
        GitHubWebhookDelivery processing = new GitHubWebhookDelivery("deliv-proc", "push", 123456L, Map.of());
        setField(processing, "id", deliveryId);
        processing.setStatus(WebhookDeliveryStatus.PROCESSING);
        processing.setClaimToken(claimToken);
        processing.setAttempts(5);

        when(deliveryRepository.findByIdForUpdate(deliveryId)).thenReturn(Optional.of(processing));
        when(deliveryRepository.recordFailureIfOwned(
                eq(deliveryId), eq(claimToken), eq(6), eq(WebhookDeliveryStatus.FAILED),
                any(), eq("Boom"), any()
        )).thenReturn(1);

        int updated = worker.recordFailureAndScheduleRetry(deliveryId, claimToken, new RuntimeException("Boom"));

        assertThat(updated).isEqualTo(1);
        verify(retryHistoryRepository).completeQueuedRetries(
                eq(deliveryId), eq(GitHubWebhookRetryOutcome.FAILED), any(), eq("Boom")
        );
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
