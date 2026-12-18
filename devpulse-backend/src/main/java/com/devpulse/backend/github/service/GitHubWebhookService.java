package com.devpulse.backend.github.service;

import com.devpulse.backend.github.config.GitHubProperties;
import com.devpulse.backend.github.dto.GitHubWebhookResponse;
import com.devpulse.backend.github.entity.GitHubConnectionMode;
import com.devpulse.backend.github.entity.GitHubInstallation;
import com.devpulse.backend.github.entity.GitHubInstallationStatus;
import com.devpulse.backend.github.entity.GitHubIssueReference;
import com.devpulse.backend.github.entity.GitHubReferenceType;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import com.devpulse.backend.github.entity.GitHubWebhookDelivery;
import com.devpulse.backend.github.entity.GitHubWebhookRetryOutcome;
import com.devpulse.backend.github.entity.WebhookDeliveryStatus;
import com.devpulse.backend.github.exception.InvalidWebhookPayloadException;
import com.devpulse.backend.github.repository.GitHubInstallationRepository;
import com.devpulse.backend.github.repository.GitHubIssueReferenceRepository;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.github.repository.GitHubWebhookDeliveryRepository;
import com.devpulse.backend.github.repository.GitHubWebhookRetryHistoryRepository;
import com.devpulse.backend.github.validation.GitHubUrlValidator;
import com.devpulse.backend.issue.activity.entity.IssueActivityType;
import com.devpulse.backend.issue.activity.service.IssueActivityService;
import com.devpulse.backend.issue.entity.Issue;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Handles durable GitHub webhook ingestion ({@code RECEIVED} persistence) and transactional
 * business processing (branch/commit/PR issue linking, {@code GitHub: <username>} activity snapshots,
 * and outbox events).
 */
@Service
public class GitHubWebhookService {

    private static final Logger log = LoggerFactory.getLogger(GitHubWebhookService.class);
    private static final Pattern ISSUE_KEY_PATTERN = Pattern.compile("\\b([A-Z][A-Z0-9]{1,19}-\\d+)\\b");
    private static final String REFS_HEADS_PREFIX = "refs/heads/";

    private final GitHubWebhookDeliveryRepository deliveryRepository;
    private final GitHubWebhookRetryHistoryRepository retryHistoryRepository;
    private final GitHubRepositoryConnectionRepository connectionRepository;
    private final GitHubInstallationRepository installationRepository;
    private final GitHubIssueReferenceRepository referenceRepository;
    private final IssueRepository issueRepository;
    private final IssueActivityService activityService;
    private final OutboxEventService outboxEventService;
    private final JsonMapper jsonMapper;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate processingTransactionTemplate;

    public GitHubWebhookService(
            GitHubWebhookDeliveryRepository deliveryRepository,
            GitHubWebhookRetryHistoryRepository retryHistoryRepository,
            GitHubRepositoryConnectionRepository connectionRepository,
            GitHubInstallationRepository installationRepository,
            GitHubIssueReferenceRepository referenceRepository,
            IssueRepository issueRepository,
            IssueActivityService activityService,
            OutboxEventService outboxEventService,
            JsonMapper jsonMapper,
            GitHubProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.deliveryRepository = deliveryRepository;
        this.retryHistoryRepository = retryHistoryRepository;
        this.connectionRepository = connectionRepository;
        this.installationRepository = installationRepository;
        this.referenceRepository = referenceRepository;
        this.issueRepository = issueRepository;
        this.activityService = activityService;
        this.outboxEventService = outboxEventService;
        this.jsonMapper = jsonMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.processingTransactionTemplate = new TransactionTemplate(transactionManager);
        this.processingTransactionTemplate.setTimeout(properties.getWorkerProcessingTimeoutSeconds());
    }

    /**
     * Persists a verified webhook delivery as {@code RECEIVED} without executing business logic.
     * Duplicate delivery IDs in any state are acknowledged safely without incrementing attempts.
     */
    public GitHubWebhookResponse ingestWebhook(String deliveryId, String eventType, byte[] rawPayload) {
        Map<String, Object> payload = parsePayload(rawPayload);
        Long repositoryId = extractRepositoryId(payload);

        if (deliveryRepository.existsByGithubDeliveryId(deliveryId)) {
            log.debug("Duplicate GitHub webhook deliveryId={} accepted idempotently", deliveryId);
            return new GitHubWebhookResponse(deliveryId, eventType, "DUPLICATE_ACCEPTED");
        }

        try {
            transactionTemplate.executeWithoutResult(status -> {
                GitHubWebhookDelivery delivery = new GitHubWebhookDelivery(
                        deliveryId,
                        eventType,
                        repositoryId,
                        payload
                );
                delivery.setStatus(WebhookDeliveryStatus.RECEIVED);
                delivery.setAttempts(0);
                deliveryRepository.saveAndFlush(delivery);
            });
            return new GitHubWebhookResponse(deliveryId, eventType, "ACCEPTED");
        } catch (DataIntegrityViolationException ex) {
            log.debug("Concurrent duplicate GitHub webhook deliveryId={} accepted idempotently", deliveryId);
            return new GitHubWebhookResponse(deliveryId, eventType, "DUPLICATE_ACCEPTED");
        }
    }

    /**
     * Processes a claimed {@code PROCESSING} delivery in a single bounded PostgreSQL transaction
     * after acquiring a {@code PESSIMISTIC_WRITE} lock on the delivery row and verifying {@code claimToken}.
     */
    public boolean processClaimedDelivery(UUID deliveryRecordId, UUID claimToken) {
        if (claimToken == null) {
            return false;
        }
        Boolean processed = processingTransactionTemplate.execute(status -> {
            GitHubWebhookDelivery delivery = deliveryRepository.findByIdForUpdate(deliveryRecordId).orElse(null);
            if (delivery == null
                    || delivery.getStatus() != WebhookDeliveryStatus.PROCESSING
                    || !claimToken.equals(delivery.getClaimToken())) {
                log.warn("Aborting stale GitHub webhook processing for deliveryId={} claimToken={}",
                        deliveryRecordId, claimToken);
                return false;
            }

            handleEvent(delivery.getEventType(), delivery.getRepositoryId(), delivery.getPayload());

            Instant processedAt = Instant.now();
            delivery.setStatus(WebhookDeliveryStatus.PROCESSED);
            delivery.setProcessedAt(processedAt);
            delivery.setLockedAt(null);
            delivery.setLockedBy(null);
            delivery.setClaimToken(null);
            delivery.setLastError(null);
            deliveryRepository.saveAndFlush(delivery);
            retryHistoryRepository.completeQueuedRetries(
                    deliveryRecordId,
                    GitHubWebhookRetryOutcome.PROCESSED,
                    processedAt,
                    null
            );
            return true;
        });
        return Boolean.TRUE.equals(processed);
    }

    private void handleEvent(String eventType, Long repositoryId, Map<String, Object> payload) {
        if ("installation".equals(eventType)) {
            handleInstallationLifecycleEvent(payload);
            return;
        }
        if ("installation_repositories".equals(eventType)) {
            handleInstallationRepositoriesEvent(payload);
            return;
        }
        if (repositoryId == null) {
            return;
        }
        Optional<GitHubRepositoryConnection> connectionOpt =
                connectionRepository.findByGithubRepositoryIdAndActiveTrue(repositoryId);
        if (connectionOpt.isEmpty()) {
            return;
        }

        GitHubRepositoryConnection connection = connectionOpt.get();
        if (connection.getConnectionMode() == GitHubConnectionMode.GITHUB_APP) {
            GitHubInstallation appInstallation = connection.getAppInstallation();
            if (appInstallation == null || appInstallation.getStatus() != GitHubInstallationStatus.ACTIVE) {
                log.debug("Ignoring webhook for repositoryId={} because GitHub App installation is not ACTIVE",
                        repositoryId);
                return;
            }
            Long payloadInstallationId = extractInstallationIdNullable(payload);
            if (payloadInstallationId != null && !Objects.equals(payloadInstallationId, connection.getInstallationId())) {
                log.warn("Ignoring webhook for repositoryId={} due to installation ID mismatch", repositoryId);
                return;
            }
        }

        switch (eventType) {
            case "push" -> handlePushEvent(connection, payload);
            case "pull_request" -> handlePullRequestEvent(connection, payload);
            default -> {
                // ping and other unsupported events are safely acknowledged
            }
        }
    }

    private void handleInstallationLifecycleEvent(Map<String, Object> payload) {
        String action = requireAction(payload);
        long installationId = requireInstallationId(payload);

        GitHubInstallation installation = installationRepository
                .findByGithubInstallationIdForUpdate(installationId)
                .orElse(null);
        if (installation == null) {
            log.debug("Ignoring {} event for unknown GitHub installationId={}", action, installationId);
            return;
        }

        UUID workspaceId = installation.getWorkspace().getId();
        switch (action) {
            case "created" -> {
                if (installation.getStatus() == GitHubInstallationStatus.DELETED) {
                    log.debug("Ignoring installation.created for already DELETED installationId={}", installationId);
                }
            }
            case "suspend" -> {
                if (installation.getStatus() == GitHubInstallationStatus.ACTIVE) {
                    installation.setStatus(GitHubInstallationStatus.SUSPENDED);
                    installationRepository.saveAndFlush(installation);
                    recordInstallationOutboxEvent(
                            DomainEventTypes.GITHUB_APP_INSTALLATION_SUSPENDED,
                            installation,
                            workspaceId,
                            null
                    );
                }
            }
            case "unsuspend" -> {
                if (installation.getStatus() == GitHubInstallationStatus.SUSPENDED) {
                    installation.setStatus(GitHubInstallationStatus.ACTIVE);
                    installationRepository.saveAndFlush(installation);
                    recordInstallationOutboxEvent(
                            DomainEventTypes.GITHUB_APP_INSTALLATION_REACTIVATED,
                            installation,
                            workspaceId,
                            null
                    );
                }
            }
            case "deleted" -> {
                if (installation.getStatus() != GitHubInstallationStatus.DELETED) {
                    installation.setStatus(GitHubInstallationStatus.DELETED);
                    installationRepository.saveAndFlush(installation);
                }
                List<GitHubRepositoryConnection> appConnections = connectionRepository
                        .findByAppInstallationIdAndConnectionMode(installation.getId(), GitHubConnectionMode.GITHUB_APP);
                for (GitHubRepositoryConnection conn : appConnections) {
                    if (conn.isActive()) {
                        conn.setActive(false);
                        connectionRepository.saveAndFlush(conn);
                    }
                }
                recordInstallationOutboxEvent(
                        DomainEventTypes.GITHUB_APP_INSTALLATION_DELETED,
                        installation,
                        workspaceId,
                        null
                );
            }
            default -> log.debug("Ignoring unsupported installation lifecycle action={} for installationId={}",
                    action, installationId);
        }
    }

    private void handleInstallationRepositoriesEvent(Map<String, Object> payload) {
        String action = requireAction(payload);
        long installationId = requireInstallationId(payload);

        GitHubInstallation installation = installationRepository
                .findByGithubInstallationIdForUpdate(installationId)
                .orElse(null);
        if (installation == null || installation.getStatus() == GitHubInstallationStatus.DELETED) {
            log.debug("Ignoring installation_repositories.{} for unknown or deleted installationId={}",
                    action, installationId);
            return;
        }

        UUID workspaceId = installation.getWorkspace().getId();
        if ("added".equals(action)) {
            List<Long> addedIds = requireRepositoryIds(payload, "repositories_added");
            if (installation.getStatus() != GitHubInstallationStatus.ACTIVE || addedIds.isEmpty()) {
                return;
            }
            List<GitHubRepositoryConnection> matching = connectionRepository
                    .findByAppInstallationIdAndConnectionModeAndGithubRepositoryIdIn(
                            installation.getId(), GitHubConnectionMode.GITHUB_APP, addedIds
                    );
            for (GitHubRepositoryConnection conn : matching) {
                if (!conn.isActive()) {
                    conn.setActive(true);
                    connectionRepository.saveAndFlush(conn);
                    recordRepositoryAccessOutboxEvent(
                            DomainEventTypes.GITHUB_APP_REPOSITORY_RESTORED,
                            conn,
                            workspaceId
                    );
                }
            }
        } else if ("removed".equals(action)) {
            List<Long> removedIds = requireRepositoryIds(payload, "repositories_removed");
            if (removedIds.isEmpty()) {
                return;
            }
            List<GitHubRepositoryConnection> matching = connectionRepository
                    .findByAppInstallationIdAndConnectionModeAndGithubRepositoryIdIn(
                            installation.getId(), GitHubConnectionMode.GITHUB_APP, removedIds
                    );
            for (GitHubRepositoryConnection conn : matching) {
                if (conn.isActive()) {
                    conn.setActive(false);
                    connectionRepository.saveAndFlush(conn);
                    recordRepositoryAccessOutboxEvent(
                            DomainEventTypes.GITHUB_APP_REPOSITORY_ACCESS_REVOKED,
                            conn,
                            workspaceId
                    );
                }
            }
        }
    }

    private void recordInstallationOutboxEvent(
            String eventType,
            GitHubInstallation installation,
            UUID workspaceId,
            UUID projectId
    ) {
        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("installationRecordId", installation.getId().toString());
        eventPayload.put("githubInstallationId", installation.getGithubInstallationId());
        eventPayload.put("workspaceId", workspaceId.toString());
        eventPayload.put("status", installation.getStatus().name());
        if (projectId != null) {
            eventPayload.put("projectId", projectId.toString());
        }
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_GITHUB_INSTALLATION,
                installation.getId(),
                eventType,
                        eventPayload
        );
    }

    private void recordRepositoryAccessOutboxEvent(
            String eventType,
            GitHubRepositoryConnection connection,
            UUID workspaceId
    ) {
        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("connectionId", connection.getId().toString());
        eventPayload.put("workspaceId", workspaceId.toString());
        eventPayload.put("projectId", connection.getProject().getId().toString());
        eventPayload.put("githubRepositoryId", connection.getGithubRepositoryId());
        eventPayload.put("fullName", connection.getFullName());
        eventPayload.put("active", connection.isActive());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_GITHUB_REPOSITORY,
                connection.getId(),
                eventType,
                eventPayload
        );
    }

    private String requireAction(Map<String, Object> payload) {
        String action = stringOrNull(payload.get("action"));
        if (action == null) {
            throw new InvalidWebhookPayloadException("GitHub lifecycle webhook payload missing action");
        }
        return action.toLowerCase(Locale.ROOT);
    }

    private long requireInstallationId(Map<String, Object> payload) {
        Long id = extractInstallationIdNullable(payload);
        if (id == null || id <= 0) {
            throw new InvalidWebhookPayloadException("GitHub lifecycle webhook payload missing valid installation.id");
        }
        return id;
    }

    private Long extractInstallationIdNullable(Map<String, Object> payload) {
        Object instRaw = payload.get("installation");
        if (!(instRaw instanceof Map<?, ?> instMap)) {
            return null;
        }
        Object idRaw = instMap.get("id");
        if (idRaw instanceof Number number && number.longValue() > 0) {
            return number.longValue();
        }
        return null;
    }

    private List<Long> requireRepositoryIds(Map<String, Object> payload, String fieldName) {
        Object rawList = payload.get(fieldName);
        if (!(rawList instanceof List<?> items)) {
            throw new InvalidWebhookPayloadException("GitHub lifecycle webhook payload missing list: " + fieldName);
        }
        List<Long> ids = new java.util.ArrayList<>(items.size());
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> repoMap)) {
                throw new InvalidWebhookPayloadException("Malformed repository entry in " + fieldName);
            }
            Object idRaw = repoMap.get("id");
            if (!(idRaw instanceof Number number) || number.longValue() <= 0) {
                throw new InvalidWebhookPayloadException("Malformed repository id in " + fieldName);
            }
            ids.add(number.longValue());
        }
        return ids;
    }

    @SuppressWarnings("unchecked")
    private void handlePushEvent(GitHubRepositoryConnection connection, Map<String, Object> payload) {
        Object commitsRaw = payload.get("commits");
        if (!(commitsRaw instanceof List<?> commits)) {
            return;
        }

        String branchName = stripRefsHeads(stringOrNull(payload.get("ref")));
        Set<String> branchKeys = branchName != null ? extractIssueKeys(branchName) : Set.of();

        UUID projectId = connection.getProject().getId();
        UUID workspaceId = connection.getProject().getWorkspace().getId();

        for (Object item : commits) {
            if (!(item instanceof Map<?, ?> commitMapRaw)) {
                continue;
            }
            Map<String, Object> commit = (Map<String, Object>) commitMapRaw;
            String sha = stringOrNull(commit.get("id"));
            String message = stringOrNull(commit.get("message"));
            String url = stringOrNull(commit.get("url"));
            if (sha == null || message == null || !GitHubUrlValidator.isValidWebhookReferenceUrl(url)) {
                continue;
            }

            String authorLogin = GitHubUrlValidator.sanitizePlainText(extractCommitAuthor(commit));
            String actorSnapshot = formatGitHubActor(authorLogin);
            String title = GitHubUrlValidator.sanitizePlainText(firstLine(message, 500));

            Set<String> issueKeys = new LinkedHashSet<>(branchKeys);
            issueKeys.addAll(extractIssueKeys(message));

            for (String issueKey : issueKeys) {
                Optional<Issue> issueOpt = issueRepository.findByProjectIdAndIssueKeyIgnoreCase(projectId, issueKey);
                if (issueOpt.isEmpty()) {
                    continue;
                }
                Issue issue = issueOpt.get();

                int inserted = referenceRepository.insertIfAbsent(
                        issue.getId(),
                        connection.getGithubRepositoryId(),
                        GitHubReferenceType.COMMIT.name(),
                        sha,
                        title,
                        url,
                        authorLogin,
                        "committed",
                        null
                );
                if (inserted == 0) {
                    continue;
                }

                Map<String, Object> activityMeta = new LinkedHashMap<>();
                activityMeta.put("commitSha", sha);
                activityMeta.put("url", url);
                if (authorLogin != null) {
                    activityMeta.put("author", authorLogin);
                }
                activityService.recordActivity(
                        issue,
                        null,
                        actorSnapshot,
                        IssueActivityType.GITHUB_COMMIT_LINKED,
                        "linked GitHub commit " + shortSha(sha),
                        activityMeta
                );

                recordOutboxReferenceEvent(workspaceId, projectId, issue, GitHubReferenceType.COMMIT, sha, url, "committed");
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void handlePullRequestEvent(GitHubRepositoryConnection connection, Map<String, Object> payload) {
        String action = stringOrNull(payload.get("action"));
        if (action == null) {
            return;
        }

        Object prRaw = payload.get("pull_request");
        if (!(prRaw instanceof Map<?, ?> prMapRaw)) {
            return;
        }
        Map<String, Object> pr = (Map<String, Object>) prMapRaw;
        Object numberRaw = pr.get("number");
        String title = GitHubUrlValidator.sanitizePlainText(stringOrNull(pr.get("title")));
        String body = stringOrNull(pr.get("body"));
        String url = stringOrNull(pr.get("html_url"));
        if (numberRaw == null || title == null || !GitHubUrlValidator.isValidWebhookReferenceUrl(url)) {
            return;
        }

        boolean merged = Boolean.TRUE.equals(pr.get("merged"));
        boolean isOpened = "opened".equals(action);
        boolean isUpdatedAction = "synchronize".equals(action) || "edited".equals(action);
        boolean isMergedAction = "closed".equals(action) && merged;
        if (!isOpened && !isUpdatedAction && !isMergedAction) {
            // Unsupported PR actions (e.g., labeled, assigned, closed without merge) are safely ignored
            return;
        }

        String prNumber = String.valueOf(numberRaw);
        String rawState = stringOrNull(pr.get("state"));
        String effectiveState = merged ? "merged" : (rawState != null ? rawState : "open");
        String authorLogin = GitHubUrlValidator.sanitizePlainText(extractNestedString(pr, "user", "login"));
        String actorSnapshot = formatGitHubActor(authorLogin);
        String sourceBranch = extractNestedString(pr, "head", "ref");
        String headSha = truncateNullable(extractNestedString(pr, "head", "sha"), 64);
        String truncatedTitle = truncate(title, 500);

        Set<String> issueKeys = new LinkedHashSet<>();
        if (sourceBranch != null) {
            issueKeys.addAll(extractIssueKeys(sourceBranch));
        }
        issueKeys.addAll(extractIssueKeys(title));
        if (body != null) {
            issueKeys.addAll(extractIssueKeys(body));
        }
        if (issueKeys.isEmpty()) {
            return;
        }

        UUID projectId = connection.getProject().getId();
        UUID workspaceId = connection.getProject().getWorkspace().getId();

        for (String issueKey : issueKeys) {
            Optional<Issue> issueOpt = issueRepository.findByProjectIdAndIssueKeyIgnoreCase(projectId, issueKey);
            if (issueOpt.isEmpty()) {
                continue;
            }
            Issue issue = issueOpt.get();

            int inserted = referenceRepository.insertIfAbsent(
                    issue.getId(),
                    connection.getGithubRepositoryId(),
                    GitHubReferenceType.PULL_REQUEST.name(),
                    prNumber,
                    truncatedTitle,
                    url,
                    authorLogin,
                    effectiveState,
                    headSha
            );

            if (inserted > 0) {
                IssueActivityType activityType;
                String verb;
                if (isMergedAction) {
                    activityType = IssueActivityType.GITHUB_PULL_REQUEST_MERGED;
                    verb = "merged";
                } else if (isOpened) {
                    activityType = IssueActivityType.GITHUB_PULL_REQUEST_OPENED;
                    verb = "opened";
                } else {
                    activityType = IssueActivityType.GITHUB_PULL_REQUEST_UPDATED;
                    verb = "updated";
                }

                recordPullRequestActivityAndOutbox(
                        workspaceId, projectId, issue, actorSnapshot, activityType, verb,
                        prNumber, effectiveState, url
                );
                continue;
            }

            GitHubIssueReference existing = referenceRepository
                    .findByIssueIdAndReferenceTypeAndExternalIdForUpdate(
                            issue.getId(), GitHubReferenceType.PULL_REQUEST, prNumber
                    )
                    .orElse(null);
            if (existing == null) {
                continue;
            }

            if (isOpened) {
                // Duplicate 'opened' delivery for already-linked PR must not duplicate OPENED activity
                continue;
            }

            if (isMergedAction) {
                if (!"merged".equals(existing.getState())) {
                    existing.setState("merged");
                    existing.setTitle(truncatedTitle);
                    existing.setHeadSha(headSha);
                    referenceRepository.saveAndFlush(existing);
                    recordPullRequestActivityAndOutbox(
                            workspaceId, projectId, issue, actorSnapshot,
                            IssueActivityType.GITHUB_PULL_REQUEST_MERGED, "merged",
                            prNumber, "merged", url
                    );
                }
                continue;
            }

            if (isUpdatedAction) {
                boolean stateChanged = !Objects.equals(effectiveState, existing.getState());
                boolean titleChanged = !Objects.equals(truncatedTitle, existing.getTitle());
                boolean headShaChanged = headSha != null && !Objects.equals(headSha, existing.getHeadSha());
                if (stateChanged || titleChanged || headShaChanged) {
                    existing.setState(effectiveState);
                    existing.setTitle(truncatedTitle);
                    if (headSha != null) {
                        existing.setHeadSha(headSha);
                    }
                    referenceRepository.saveAndFlush(existing);
                    recordPullRequestActivityAndOutbox(
                            workspaceId, projectId, issue, actorSnapshot,
                            IssueActivityType.GITHUB_PULL_REQUEST_UPDATED, "updated",
                            prNumber, effectiveState, url
                    );
                }
            }
        }
    }

    private void recordPullRequestActivityAndOutbox(
            UUID workspaceId,
            UUID projectId,
            Issue issue,
            String actorSnapshot,
            IssueActivityType activityType,
            String verb,
            String prNumber,
            String state,
            String url
    ) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("prNumber", prNumber);
        meta.put("state", state);
        meta.put("url", url);
        activityService.recordActivity(
                issue,
                null,
                actorSnapshot,
                activityType,
                verb + " GitHub PR #" + prNumber,
                meta
        );
        recordOutboxReferenceEvent(workspaceId, projectId, issue, GitHubReferenceType.PULL_REQUEST, prNumber, url, state);
    }

    private void recordOutboxReferenceEvent(
            UUID workspaceId,
            UUID projectId,
            Issue issue,
            GitHubReferenceType referenceType,
            String externalId,
            String url,
            String state
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("workspaceId", workspaceId.toString());
        payload.put("projectId", projectId.toString());
        payload.put("issueId", issue.getId().toString());
        payload.put("issueKey", issue.getIssueKey());
        payload.put("referenceType", referenceType.name());
        payload.put("externalId", externalId);
        payload.put("url", url);
        payload.put("state", state);
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_ISSUE,
                issue.getId(),
                DomainEventTypes.GITHUB_ISSUE_REFERENCED,
                payload
        );
    }

    private Map<String, Object> parsePayload(byte[] rawPayload) {
        try {
            return jsonMapper.readValue(rawPayload, new TypeReference<>() {});
        } catch (Exception ex) {
            throw new InvalidWebhookPayloadException("Invalid GitHub webhook JSON payload");
        }
    }

    @SuppressWarnings("unchecked")
    private Long extractRepositoryId(Map<String, Object> payload) {
        Object repoRaw = payload.get("repository");
        if (!(repoRaw instanceof Map<?, ?> repoMap)) {
            return null;
        }
        Object idRaw = ((Map<String, Object>) repoMap).get("id");
        if (idRaw instanceof Number number) {
            return number.longValue();
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private String extractCommitAuthor(Map<String, Object> commit) {
        Object authorRaw = commit.get("author");
        if (authorRaw instanceof Map<?, ?> authorMap) {
            Map<String, Object> map = (Map<String, Object>) authorMap;
            String username = stringOrNull(map.get("username"));
            if (username != null) {
                return username;
            }
            return stringOrNull(map.get("name"));
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private String extractNestedString(Map<String, Object> parent, String key, String nestedKey) {
        Object child = parent.get(key);
        if (child instanceof Map<?, ?> childMap) {
            return stringOrNull(((Map<String, Object>) childMap).get(nestedKey));
        }
        return null;
    }

    private Set<String> extractIssueKeys(String text) {
        Set<String> keys = new LinkedHashSet<>();
        Matcher matcher = ISSUE_KEY_PATTERN.matcher(text.toUpperCase(Locale.ROOT));
        while (matcher.find()) {
            keys.add(matcher.group(1));
        }
        return keys;
    }

    private String stripRefsHeads(String ref) {
        if (ref == null) {
            return null;
        }
        return ref.startsWith(REFS_HEADS_PREFIX) ? ref.substring(REFS_HEADS_PREFIX.length()) : ref;
    }

    private String formatGitHubActor(String authorLogin) {
        if (authorLogin == null || authorLogin.isBlank()) {
            return "GitHub";
        }
        String candidate = "GitHub: " + authorLogin.trim();
        return truncate(candidate, 150);
    }

    private String stringOrNull(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.toString().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String firstLine(String text, int maxLength) {
        int newline = text.indexOf('\n');
        String line = newline >= 0 ? text.substring(0, newline).trim() : text.trim();
        return truncate(line, maxLength);
    }

    private String truncate(String text, int maxLength) {
        return text.length() > maxLength ? text.substring(0, maxLength) : text;
    }

    private String truncateNullable(String text, int maxLength) {
        return text == null ? null : truncate(text, maxLength);
    }

    private String shortSha(String sha) {
        return sha.length() > 7 ? sha.substring(0, 7) : sha;
    }
}
