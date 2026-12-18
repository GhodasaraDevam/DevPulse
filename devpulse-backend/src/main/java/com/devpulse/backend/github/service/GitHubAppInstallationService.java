package com.devpulse.backend.github.service;

import com.devpulse.backend.github.app.GitHubAppApiClient;
import com.devpulse.backend.github.app.GitHubAppInstallationInfo;
import com.devpulse.backend.github.app.GitHubInstallationRepositoryPage;
import com.devpulse.backend.github.app.GitHubInstallationRepositorySummary;
import com.devpulse.backend.github.app.GitHubInstallationTokenManager;
import com.devpulse.backend.github.config.GitHubAppProperties;
import com.devpulse.backend.github.dto.ConnectGitHubAppRepositoryRequest;
import com.devpulse.backend.github.dto.GitHubAppCallbackRequest;
import com.devpulse.backend.github.dto.GitHubAppCallbackResponse;
import com.devpulse.backend.github.dto.GitHubAppInstallUrlResponse;
import com.devpulse.backend.github.dto.GitHubAppInstallationStatusResponse;
import com.devpulse.backend.github.dto.GitHubAppRepositoryItemResponse;
import com.devpulse.backend.github.dto.GitHubAppRepositoryListResponse;
import com.devpulse.backend.github.dto.GitHubRepositoryResponse;
import com.devpulse.backend.github.entity.GitHubAppInstallState;
import com.devpulse.backend.github.entity.GitHubConnectionMode;
import com.devpulse.backend.github.entity.GitHubInstallation;
import com.devpulse.backend.github.entity.GitHubInstallationStatus;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import com.devpulse.backend.github.exception.GitHubAppDisabledException;
import com.devpulse.backend.github.exception.GitHubAppInstallationConflictException;
import com.devpulse.backend.github.exception.GitHubAppStateException;
import com.devpulse.backend.github.exception.GitHubRepositoryConflictException;
import com.devpulse.backend.github.exception.GitHubRepositoryNotFoundException;
import com.devpulse.backend.github.exception.InvalidGitHubRepositoryException;
import com.devpulse.backend.github.repository.GitHubAppInstallStateRepository;
import com.devpulse.backend.github.repository.GitHubInstallationRepository;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.github.validation.GitHubUrlValidator;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.workspace.entity.WorkspaceMember;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates authenticated GitHub App installation initiation, CSRF state callback validation,
 * workspace installation persistence, repository discovery, and verified project connection.
 */
@Service
public class GitHubAppInstallationService {

    private static final long STATE_TTL_SECONDS = 600L; // 10 minutes
    private static final int STATE_RANDOM_BYTES = 32;
    private static final int MAX_DISCOVERY_PAGES = 20;
    private static final int DISCOVERY_PAGE_SIZE = 100;
    private static final int MAX_DISCOVERY_REPOSITORIES = MAX_DISCOVERY_PAGES * DISCOVERY_PAGE_SIZE;
    private static final String CONSTRAINT_WORKSPACE_NON_DELETED = "uq_github_installations_workspace_non_deleted";
    private static final String CONSTRAINT_GITHUB_INSTALLATION_ID = "uq_github_installations_github_id";
    private static final Set<String> SUPPORTED_SETUP_ACTIONS = Set.of("install", "update", "request", "cancel");

    private final GitHubAppProperties appProperties;
    private final GitHubAppApiClient apiClient;
    private final GitHubInstallationTokenManager tokenManager;
    private final GitHubInstallationRepository installationRepository;
    private final GitHubAppInstallStateRepository installStateRepository;
    private final GitHubRepositoryConnectionRepository connectionRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final OutboxEventService outboxEventService;
    private final SecureRandom secureRandom = new SecureRandom();

    public GitHubAppInstallationService(
            GitHubAppProperties appProperties,
            GitHubAppApiClient apiClient,
            GitHubInstallationTokenManager tokenManager,
            GitHubInstallationRepository installationRepository,
            GitHubAppInstallStateRepository installStateRepository,
            GitHubRepositoryConnectionRepository connectionRepository,
            ProjectRepository projectRepository,
            WorkspaceAuthorizationService authorizationService,
            OutboxEventService outboxEventService
    ) {
        this.appProperties = appProperties;
        this.apiClient = apiClient;
        this.tokenManager = tokenManager;
        this.installationRepository = installationRepository;
        this.installStateRepository = installStateRepository;
        this.connectionRepository = connectionRepository;
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
        this.outboxEventService = outboxEventService;
    }

    @Transactional(readOnly = true)
    public GitHubAppInstallationStatusResponse getInstallationStatus(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetProject(workspaceId, projectId);

        List<GitHubInstallation> installations = installationRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId);
        GitHubInstallation activeOrLatest = installations.stream()
                .filter(i -> i.getStatus() == GitHubInstallationStatus.ACTIVE)
                .findFirst()
                .orElse(installations.isEmpty() ? null : installations.get(0));

        if (activeOrLatest == null) {
            return new GitHubAppInstallationStatusResponse(
                    appProperties.isEnabled(),
                    appProperties.isManualConnectionEnabled(),
                    false,
                    null,
                    null,
                    null,
                    null
            );
        }

        return new GitHubAppInstallationStatusResponse(
                appProperties.isEnabled(),
                appProperties.isManualConnectionEnabled(),
                activeOrLatest.getStatus() == GitHubInstallationStatus.ACTIVE,
                activeOrLatest.getGithubInstallationId(),
                activeOrLatest.getAccountLogin(),
                activeOrLatest.getAccountType(),
                activeOrLatest.getStatus()
        );
    }

    @Transactional
    public GitHubAppInstallUrlResponse initiateInstallation(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId
    ) {
        WorkspaceMember actor = authorizationService.requireRole(
                workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER
        );
        ensureAppEnabled();
        Project project = verifyAndGetProject(workspaceId, projectId);

        String rawState = generateRandomState();
        String stateHash = sha256Hex(rawState);
        Instant expiresAt = Instant.now().plusSeconds(STATE_TTL_SECONDS);

        installStateRepository.saveAndFlush(new GitHubAppInstallState(
                stateHash,
                project.getWorkspace(),
                project,
                actor.getUser(),
                expiresAt
        ));

        String slug = appProperties.getAppSlug().trim();
        String installUrl = "https://github.com/apps/"
                + URLEncoder.encode(slug, StandardCharsets.UTF_8)
                + "/installations/new?state="
                + URLEncoder.encode(rawState, StandardCharsets.UTF_8);

        return new GitHubAppInstallUrlResponse(installUrl, expiresAt);
    }

    @Transactional
    public GitHubAppCallbackResponse handleCallback(UUID actorUserId, GitHubAppCallbackRequest request) {
        ensureAppEnabled();

        String action = request.setupAction().trim().toLowerCase(Locale.ROOT);
        if (!SUPPORTED_SETUP_ACTIONS.contains(action)) {
            throw new GitHubAppStateException("Unsupported GitHub App setup action");
        }

        String stateHash = sha256Hex(request.state().trim());
        GitHubAppInstallState stateRecord = installStateRepository.findByStateHash(stateHash)
                .orElseThrow(() -> new GitHubAppStateException("Invalid or expired GitHub App installation state"));

        if (!stateRecord.getUser().getId().equals(actorUserId)) {
            throw new GitHubAppStateException("GitHub App installation state does not match authenticated user");
        }

        Instant now = Instant.now();
        if (stateRecord.getUsedAt() != null || !stateRecord.getExpiresAt().isAfter(now)) {
            throw new GitHubAppStateException("GitHub App installation state has expired or already been used");
        }

        UUID workspaceId = stateRecord.getWorkspace().getId();
        UUID projectId = stateRecord.getProject().getId();

        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        Project project = verifyAndGetProject(workspaceId, projectId);

        int consumed = installStateRepository.consumeValidState(stateHash, workspaceId, projectId, actorUserId, now);
        if (consumed != 1) {
            throw new GitHubAppStateException("GitHub App installation state has expired or already been used");
        }

        if ("cancel".equals(action)) {
            return new GitHubAppCallbackResponse(
                    null, null, null, null, null, action, workspaceId, projectId
            );
        }

        if (request.installationId() == null || request.installationId() <= 0) {
            throw new GitHubAppStateException("GitHub installation ID is required for setup action " + action);
        }

        GitHubAppInstallationInfo info = apiClient.getInstallation(request.installationId());
        if (info.id() != request.installationId()) {
            throw new GitHubAppStateException("GitHub installation response ID did not match requested installation ID");
        }
        if (info.suspended()) {
            throw new GitHubAppInstallationConflictException("GitHub App installation is suspended");
        }

        GitHubInstallation saved = upsertWorkspaceInstallation(project, stateRecord, info);
        return new GitHubAppCallbackResponse(
                saved.getId(),
                saved.getGithubInstallationId(),
                saved.getAccountLogin(),
                saved.getAccountType(),
                saved.getStatus(),
                action,
                workspaceId,
                projectId
        );
    }

    @Transactional(readOnly = true)
    public GitHubAppRepositoryListResponse listAvailableRepositories(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId,
            int page,
            int perPage
    ) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        ensureAppEnabled();
        verifyAndGetProject(workspaceId, projectId);

        int safePerPage = Math.min(Math.max(perPage, 1), DISCOVERY_PAGE_SIZE);
        if (page < 1 || (long) page * safePerPage > MAX_DISCOVERY_REPOSITORIES) {
            throw new InvalidGitHubRepositoryException(
                    "Repository discovery is bounded to the first " + MAX_DISCOVERY_REPOSITORIES + " repositories"
            );
        }

        GitHubInstallation installation = requireActiveWorkspaceInstallation(workspaceId);
        GitHubInstallationRepositoryPage repoPage = tokenManager.executeWithInstallationToken(
                installation.getGithubInstallationId(),
                token -> apiClient.listInstallationRepositories(token, page, safePerPage)
        );

        List<GitHubAppRepositoryItemResponse> items = repoPage.repositories().stream()
                .map(repo -> new GitHubAppRepositoryItemResponse(
                        repo.id(),
                        repo.ownerLogin(),
                        repo.name(),
                        repo.fullName(),
                        repo.htmlUrl(),
                        repo.defaultBranch(),
                        repo.privateRepo()
                ))
                .toList();

        boolean hasNext = repoPage.hasNext() && ((long) repoPage.page() * repoPage.perPage() < MAX_DISCOVERY_REPOSITORIES);
        return new GitHubAppRepositoryListResponse(
                repoPage.totalCount(),
                repoPage.page(),
                repoPage.perPage(),
                hasNext,
                items
        );
    }

    @Transactional
    public GitHubRepositoryResponse connectAppRepository(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId,
            ConnectGitHubAppRepositoryRequest request
    ) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        ensureAppEnabled();
        Project project = verifyAndGetProject(workspaceId, projectId);

        if (connectionRepository.existsByProjectId(projectId)) {
            throw new GitHubRepositoryConflictException("Project already has a connected GitHub repository");
        }
        if (connectionRepository.existsByGithubRepositoryId(request.githubRepositoryId())) {
            throw new GitHubRepositoryConflictException("GitHub repository is already connected to another project");
        }

        GitHubInstallation installation = requireActiveWorkspaceInstallation(workspaceId);
        GitHubInstallationRepositorySummary verifiedRepo = findAccessibleRepository(
                installation.getGithubInstallationId(),
                request.githubRepositoryId()
        );

        if (!GitHubUrlValidator.isRepositoryUrlConsistent(
                verifiedRepo.htmlUrl(), verifiedRepo.ownerLogin(), verifiedRepo.name())) {
            throw new InvalidGitHubRepositoryException(
                    "GitHub repository URL is inconsistent with owner and repository name"
            );
        }

        GitHubRepositoryConnection connection = new GitHubRepositoryConnection(
                project,
                verifiedRepo.id(),
                verifiedRepo.ownerLogin().trim(),
                verifiedRepo.name().trim(),
                verifiedRepo.fullName().trim(),
                verifiedRepo.htmlUrl().trim(),
                verifiedRepo.defaultBranch(),
                installation.getGithubInstallationId()
        );
        connection.setConnectionMode(GitHubConnectionMode.GITHUB_APP);
        connection.setAppInstallation(installation);

        GitHubRepositoryConnection saved;
        try {
            saved = connectionRepository.saveAndFlush(connection);
        } catch (DataIntegrityViolationException ex) {
            throw new GitHubRepositoryConflictException("GitHub repository connection conflicts with an existing link");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("connectionId", saved.getId().toString());
        payload.put("workspaceId", workspaceId.toString());
        payload.put("projectId", projectId.toString());
        payload.put("githubRepositoryId", saved.getGithubRepositoryId());
        payload.put("fullName", saved.getFullName());
        payload.put("connectedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_GITHUB_REPOSITORY,
                saved.getId(),
                DomainEventTypes.GITHUB_REPOSITORY_CONNECTED,
                payload
        );

        return new GitHubRepositoryResponse(
                saved.getId(),
                workspaceId,
                projectId,
                saved.getGithubRepositoryId(),
                saved.getOwnerLogin(),
                saved.getRepositoryName(),
                saved.getFullName(),
                saved.getHtmlUrl(),
                saved.getDefaultBranch(),
                saved.getInstallationId(),
                saved.getConnectionMode(),
                saved.isActive(),
                saved.getCreatedAt(),
                saved.getUpdatedAt()
        );
    }

    private GitHubInstallation upsertWorkspaceInstallation(
            Project project,
            GitHubAppInstallState stateRecord,
            GitHubAppInstallationInfo info
    ) {
        UUID workspaceId = project.getWorkspace().getId();
        GitHubInstallation existingByExternalId = installationRepository.findByGithubInstallationId(info.id())
                .orElse(null);
        if (existingByExternalId != null) {
            if (!existingByExternalId.getWorkspace().getId().equals(workspaceId)) {
                throw new GitHubAppInstallationConflictException(
                        "GitHub App installation is already linked to another workspace"
                );
            }
            existingByExternalId.setAccountLogin(info.accountLogin());
            existingByExternalId.setAccountType(info.accountType());
            existingByExternalId.setStatus(GitHubInstallationStatus.ACTIVE);
            return installationRepository.saveAndFlush(existingByExternalId);
        }

        GitHubInstallation existingForWorkspace = installationRepository
                .findByWorkspaceIdAndStatusNot(workspaceId, GitHubInstallationStatus.DELETED)
                .orElse(null);
        if (existingForWorkspace != null) {
            throw new GitHubAppInstallationConflictException(
                    "Workspace already has a connected GitHub App installation"
            );
        }

        try {
            return installationRepository.saveAndFlush(new GitHubInstallation(
                    project.getWorkspace(),
                    info.id(),
                    info.accountLogin(),
                    info.accountType(),
                    GitHubInstallationStatus.ACTIVE,
                    stateRecord.getUser()
            ));
        } catch (DataIntegrityViolationException ex) {
            if (isInstallationOwnershipConstraintViolation(ex)) {
                throw new GitHubAppInstallationConflictException(
                        "GitHub App installation conflicts with an existing workspace installation"
                );
            }
            throw ex;
        }
    }

    private static boolean isInstallationOwnershipConstraintViolation(DataIntegrityViolationException ex) {
        Throwable current = ex;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && (message.contains(CONSTRAINT_WORKSPACE_NON_DELETED)
                    || message.contains(CONSTRAINT_GITHUB_INSTALLATION_ID))) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private GitHubInstallation requireActiveWorkspaceInstallation(UUID workspaceId) {
        List<GitHubInstallation> installations = installationRepository.findByWorkspaceIdOrderByCreatedAtDesc(workspaceId);
        if (installations.isEmpty()) {
            throw new GitHubAppInstallationConflictException(
                    "Workspace does not have a connected GitHub App installation"
            );
        }
        return installations.stream()
                .filter(i -> i.getStatus() == GitHubInstallationStatus.ACTIVE)
                .findFirst()
                .orElseThrow(() -> new GitHubAppInstallationConflictException(
                        "Workspace GitHub App installation is not active"
                ));
    }

    private GitHubInstallationRepositorySummary findAccessibleRepository(
            long githubInstallationId,
            long targetRepositoryId
    ) {
        return tokenManager.executeWithInstallationToken(githubInstallationId, token -> {
            int page = 1;
            while (page <= MAX_DISCOVERY_PAGES) {
                GitHubInstallationRepositoryPage repoPage = apiClient.listInstallationRepositories(
                        token, page, DISCOVERY_PAGE_SIZE
                );
                for (GitHubInstallationRepositorySummary repo : repoPage.repositories()) {
                    if (repo.id() == targetRepositoryId) {
                        return repo;
                    }
                }
                if (!repoPage.hasNext()) {
                    break;
                }
                page++;
            }
            throw new GitHubRepositoryNotFoundException(
                    "Selected repository is not accessible to this workspace's GitHub App installation"
            );
        });
    }

    private Project verifyAndGetProject(UUID workspaceId, UUID projectId) {
        return projectRepository.findByIdAndWorkspaceId(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));
    }

    private void ensureAppEnabled() {
        if (!appProperties.isEnabled()) {
            throw new GitHubAppDisabledException("GitHub App integration is disabled");
        }
    }

    private String generateRandomState() {
        byte[] bytes = new byte[STATE_RANDOM_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
