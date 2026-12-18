package com.devpulse.backend.github.service;

import com.devpulse.backend.github.dto.GitHubWebhookFailureSummary;
import com.devpulse.backend.github.dto.GitHubWebhookHealthResponse;
import com.devpulse.backend.github.dto.GitHubWebhookRetryResponse;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import com.devpulse.backend.github.entity.GitHubWebhookDelivery;
import com.devpulse.backend.github.entity.GitHubWebhookRetryHistory;
import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import com.devpulse.backend.github.exception.GitHubRepositoryNotFoundException;
import com.devpulse.backend.github.exception.GitHubWebhookDeliveryConflictException;
import com.devpulse.backend.github.exception.GitHubWebhookDeliveryNotFoundException;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.github.repository.GitHubWebhookDeliveryRepository;
import com.devpulse.backend.github.repository.GitHubWebhookRetryHistoryRepository;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Provides project-scoped GitHub webhook delivery observability and auditable manual retries.
 */
@Service
public class GitHubWebhookObservabilityService {

    private static final int MAX_RECENT_FAILURES = 10;

    private final GitHubRepositoryConnectionRepository connectionRepository;
    private final GitHubWebhookDeliveryRepository deliveryRepository;
    private final GitHubWebhookRetryHistoryRepository retryHistoryRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceAuthorizationService authorizationService;

    public GitHubWebhookObservabilityService(
            GitHubRepositoryConnectionRepository connectionRepository,
            GitHubWebhookDeliveryRepository deliveryRepository,
            GitHubWebhookRetryHistoryRepository retryHistoryRepository,
            ProjectRepository projectRepository,
            WorkspaceAuthorizationService authorizationService
    ) {
        this.connectionRepository = connectionRepository;
        this.deliveryRepository = deliveryRepository;
        this.retryHistoryRepository = retryHistoryRepository;
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public GitHubWebhookHealthResponse getWebhookHealth(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId
    ) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        verifyProject(workspaceId, projectId);

        Map<String, Long> counts = initializeStatusCounts();
        Optional<GitHubRepositoryConnection> connectionOpt = connectionRepository.findByProjectId(projectId);
        if (connectionOpt.isEmpty() || !connectionOpt.get().isActive()) {
            return new GitHubWebhookHealthResponse(false, 0L, counts, null, null, List.of());
        }

        long repositoryId = connectionOpt.get().getGithubRepositoryId();
        long total = 0L;
        for (Object[] row : deliveryRepository.countByStatusForRepository(repositoryId)) {
            WebhookDeliveryStatus status = (WebhookDeliveryStatus) row[0];
            long count = ((Number) row[1]).longValue();
            counts.put(status.name(), count);
            total += count;
        }

        Instant lastReceivedAt = null;
        Instant lastProcessedAt = null;
        List<Object[]> timestampRows = deliveryRepository.findTimestampsForRepository(repositoryId);
        if (!timestampRows.isEmpty()) {
            Object[] row = timestampRows.get(0);
            if (row != null) {
                lastReceivedAt = (Instant) row[0];
                lastProcessedAt = (Instant) row[1];
            }
        }

        List<GitHubWebhookFailureSummary> recentFailures = deliveryRepository
                .findRecentFailedDeliveries(repositoryId, PageRequest.of(0, MAX_RECENT_FAILURES))
                .stream()
                .map(d -> new GitHubWebhookFailureSummary(
                        d.getId(),
                        d.getGithubDeliveryId(),
                        d.getEventType(),
                        d.getAttempts(),
                        d.getLastFailedAt(),
                        d.getLastError(),
                        d.getReceivedAt()
                ))
                .toList();

        return new GitHubWebhookHealthResponse(
                true,
                total,
                counts,
                lastReceivedAt,
                lastProcessedAt,
                recentFailures
        );
    }

    /**
     * Re-queues an eligible {@code FAILED} webhook delivery for a single controlled retry attempt while
     * preserving the original {@code attempts} counter and recording an immutable audit entry.
     */
    @Transactional
    public GitHubWebhookRetryResponse retryFailedDelivery(
            UUID workspaceId,
            UUID projectId,
            UUID deliveryId,
            UUID actorUserId
    ) {
        WorkspaceMember actor = authorizationService.requireRole(
                workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER
        );
        verifyProject(workspaceId, projectId);

        GitHubRepositoryConnection connection = connectionRepository.findByProjectId(projectId)
                .filter(GitHubRepositoryConnection::isActive)
                .orElseThrow(() -> new GitHubRepositoryNotFoundException(
                        "Project does not have an active connected GitHub repository"
                ));

        GitHubWebhookDelivery delivery = deliveryRepository.findByIdForUpdate(deliveryId)
                .filter(d -> Objects.equals(d.getRepositoryId(), connection.getGithubRepositoryId()))
                .orElseThrow(() -> new GitHubWebhookDeliveryNotFoundException(
                        "Webhook delivery not found for this project"
                ));

        if (delivery.getStatus() != WebhookDeliveryStatus.FAILED) {
            throw new GitHubWebhookDeliveryConflictException(
                    "Only FAILED webhook deliveries can be retried; current status is " + delivery.getStatus()
            );
        }

        int previousAttempts = delivery.getAttempts();
        GitHubWebhookRetryHistory auditEntry = retryHistoryRepository.saveAndFlush(
                new GitHubWebhookRetryHistory(
                        delivery,
                        actor.getUser(),
                        delivery.getStatus(),
                        previousAttempts,
                        delivery.getLastError()
                )
        );

        delivery.setStatus(WebhookDeliveryStatus.RECEIVED);
        delivery.setNextAttemptAt(Instant.now());
        delivery.setLockedAt(null);
        delivery.setLockedBy(null);
        delivery.setClaimToken(null);
        deliveryRepository.saveAndFlush(delivery);

        return new GitHubWebhookRetryResponse(
                delivery.getId(),
                delivery.getGithubDeliveryId(),
                delivery.getStatus(),
                previousAttempts,
                auditEntry.getId(),
                auditEntry.getRequestedAt()
        );
    }

    private void verifyProject(UUID workspaceId, UUID projectId) {
        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
    }

    private Map<String, Long> initializeStatusCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (WebhookDeliveryStatus status : WebhookDeliveryStatus.values()) {
            counts.put(status.name(), 0L);
        }
        return counts;
    }
}
