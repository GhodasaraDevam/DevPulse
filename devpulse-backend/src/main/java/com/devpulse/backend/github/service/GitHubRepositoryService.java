package com.devpulse.backend.github.service;

import com.devpulse.backend.github.config.GitHubAppProperties;
import com.devpulse.backend.github.dto.ConnectGitHubRepositoryRequest;
import com.devpulse.backend.github.dto.GitHubRepositoryResponse;
import com.devpulse.backend.github.entity.GitHubRepositoryConnection;
import com.devpulse.backend.github.exception.GitHubRepositoryConflictException;
import com.devpulse.backend.github.exception.GitHubRepositoryNotFoundException;
import com.devpulse.backend.github.exception.InvalidGitHubRepositoryException;
import com.devpulse.backend.github.repository.GitHubRepositoryConnectionRepository;
import com.devpulse.backend.github.validation.GitHubUrlValidator;
import com.devpulse.backend.outbox.dto.DomainEventTypes;
import com.devpulse.backend.outbox.service.OutboxEventService;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.workspace.entity.WorkspaceRole;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages project-scoped GitHub repository connections with workspace RBAC and outbox events.
 *
 * <p>Trust boundary: initial repository registration records validated metadata supplied by an
 * authorized workspace ADMIN/MAINTAINER. Webhook payloads are only accepted for registered
 * repositories and must pass HMAC-SHA256 verification.
 */
@Service
public class GitHubRepositoryService {

    private final GitHubRepositoryConnectionRepository connectionRepository;
    private final ProjectRepository projectRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final OutboxEventService outboxEventService;
    private final GitHubAppProperties appProperties;

    public GitHubRepositoryService(
            GitHubRepositoryConnectionRepository connectionRepository,
            ProjectRepository projectRepository,
            WorkspaceAuthorizationService authorizationService,
            OutboxEventService outboxEventService,
            GitHubAppProperties appProperties
    ) {
        this.connectionRepository = connectionRepository;
        this.projectRepository = projectRepository;
        this.authorizationService = authorizationService;
        this.outboxEventService = outboxEventService;
        this.appProperties = appProperties;
    }

    @Transactional
    public GitHubRepositoryResponse connectRepository(
            UUID workspaceId,
            UUID projectId,
            UUID actorUserId,
            ConnectGitHubRepositoryRequest request
    ) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        if (!appProperties.isManualConnectionEnabled()) {
            throw new GitHubRepositoryConflictException("Manual GitHub repository connections are disabled");
        }
        if (!GitHubUrlValidator.isRepositoryUrlConsistent(
                request.htmlUrl(), request.ownerLogin(), request.repositoryName())) {
            throw new InvalidGitHubRepositoryException(
                    "HTML URL owner and repository name must match ownerLogin and repositoryName");
        }
        Project project = verifyAndGetProject(workspaceId, projectId);

        if (connectionRepository.existsByProjectId(projectId)) {
            throw new GitHubRepositoryConflictException("Project already has a connected GitHub repository");
        }
        if (connectionRepository.existsByGithubRepositoryId(request.githubRepositoryId())) {
            throw new GitHubRepositoryConflictException("GitHub repository is already connected to another project");
        }

        String owner = request.ownerLogin().trim();
        String repoName = request.repositoryName().trim();
        String fullName = owner + "/" + repoName;
        String htmlUrl = request.htmlUrl().trim();
        String defaultBranch = request.defaultBranch() != null && !request.defaultBranch().trim().isEmpty()
                ? request.defaultBranch().trim()
                : null;

        GitHubRepositoryConnection connection = new GitHubRepositoryConnection(
                project,
                request.githubRepositoryId(),
                owner,
                repoName,
                fullName,
                htmlUrl,
                defaultBranch,
                request.installationId()
        );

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

        return toResponse(saved, workspaceId, projectId);
    }

    @Transactional(readOnly = true)
    public GitHubRepositoryResponse getRepository(UUID workspaceId, UUID projectId, UUID actorUserId) {
        authorizationService.requireMembership(workspaceId, actorUserId);
        verifyAndGetProject(workspaceId, projectId);

        GitHubRepositoryConnection connection = connectionRepository.findByProjectId(projectId)
                .orElseThrow(() -> new GitHubRepositoryNotFoundException("GitHub repository connection not found"));

        return toResponse(connection, workspaceId, projectId);
    }

    @Transactional
    public void disconnectRepository(UUID workspaceId, UUID projectId, UUID actorUserId) {
        authorizationService.requireRole(workspaceId, actorUserId, WorkspaceRole.ADMIN, WorkspaceRole.MAINTAINER);
        if (!appProperties.isManualConnectionEnabled()) {
            throw new GitHubRepositoryConflictException("Manual GitHub repository connections are disabled");
        }
        verifyAndGetProject(workspaceId, projectId);

        GitHubRepositoryConnection connection = connectionRepository.findByProjectId(projectId)
                .orElseThrow(() -> new GitHubRepositoryNotFoundException("GitHub repository connection not found"));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("connectionId", connection.getId().toString());
        payload.put("workspaceId", workspaceId.toString());
        payload.put("projectId", projectId.toString());
        payload.put("githubRepositoryId", connection.getGithubRepositoryId());
        payload.put("fullName", connection.getFullName());
        payload.put("disconnectedByUserId", actorUserId.toString());
        outboxEventService.recordEvent(
                DomainEventTypes.AGGREGATE_GITHUB_REPOSITORY,
                connection.getId(),
                DomainEventTypes.GITHUB_REPOSITORY_DISCONNECTED,
                payload
        );

        connectionRepository.delete(connection);
    }

    private Project verifyAndGetProject(UUID workspaceId, UUID projectId) {
        return projectRepository.findByIdAndWorkspaceId(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));
    }

    private GitHubRepositoryResponse toResponse(
            GitHubRepositoryConnection connection,
            UUID workspaceId,
            UUID projectId
    ) {
        return new GitHubRepositoryResponse(
                connection.getId(),
                workspaceId,
                projectId,
                connection.getGithubRepositoryId(),
                connection.getOwnerLogin(),
                connection.getRepositoryName(),
                connection.getFullName(),
                connection.getHtmlUrl(),
                connection.getDefaultBranch(),
                connection.getInstallationId(),
                connection.getConnectionMode(),
                connection.isActive(),
                connection.getCreatedAt(),
                connection.getUpdatedAt()
        );
    }
}
