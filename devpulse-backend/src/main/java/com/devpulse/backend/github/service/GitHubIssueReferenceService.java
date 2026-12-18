package com.devpulse.backend.github.service;

import com.devpulse.backend.github.dto.GitHubIssueReferenceListResponse;
import com.devpulse.backend.github.dto.GitHubIssueReferenceResponse;
import com.devpulse.backend.github.entity.GitHubIssueReference;
import com.devpulse.backend.github.repository.GitHubIssueReferenceRepository;
import com.devpulse.backend.issue.repository.IssueRepository;
import com.devpulse.backend.issue.service.IssueNotFoundException;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only service for retrieving GitHub commit and pull-request references linked to an issue.
 */
@Service
public class GitHubIssueReferenceService {

    private final GitHubIssueReferenceRepository referenceRepository;
    private final ProjectRepository projectRepository;
    private final IssueRepository issueRepository;
    private final WorkspaceAuthorizationService authorizationService;

    public GitHubIssueReferenceService(
            GitHubIssueReferenceRepository referenceRepository,
            ProjectRepository projectRepository,
            IssueRepository issueRepository,
            WorkspaceAuthorizationService authorizationService
    ) {
        this.referenceRepository = referenceRepository;
        this.projectRepository = projectRepository;
        this.issueRepository = issueRepository;
        this.authorizationService = authorizationService;
    }

    @Transactional(readOnly = true)
    public GitHubIssueReferenceListResponse listReferences(
            UUID workspaceId,
            UUID projectId,
            UUID issueId,
            UUID actorUserId
    ) {
        authorizationService.requireMembership(workspaceId, actorUserId);

        if (projectRepository.findByIdAndWorkspaceId(projectId, workspaceId).isEmpty()) {
            throw new ProjectNotFoundException("Project not found");
        }
        if (issueRepository.findByIdAndProjectId(issueId, projectId).isEmpty()) {
            throw new IssueNotFoundException("Issue not found");
        }

        List<GitHubIssueReferenceResponse> items = referenceRepository
                .findByIssueIdOrderByCreatedAtDesc(issueId)
                .stream()
                .map(this::toResponse)
                .toList();

        return new GitHubIssueReferenceListResponse(items);
    }

    private GitHubIssueReferenceResponse toResponse(GitHubIssueReference ref) {
        return new GitHubIssueReferenceResponse(
                ref.getId(),
                ref.getReferenceType(),
                ref.getExternalId(),
                ref.getTitle(),
                ref.getUrl(),
                ref.getAuthorLogin(),
                ref.getState(),
                ref.getHeadSha(),
                ref.getCreatedAt(),
                ref.getUpdatedAt()
        );
    }
}
