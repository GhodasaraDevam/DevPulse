package com.devpulse.backend.issue.service;

import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Generates unique, sequential project-scoped issue keys using a pessimistic lock
 * on the parent {@link Project} row to serialize concurrent issue creation.
 */
@Service
public class IssueKeyGeneratorService {

    private final ProjectRepository projectRepository;

    public IssueKeyGeneratorService(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    public record GeneratedIssueKey(Project project, String issueKey) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public GeneratedIssueKey generateNextIssueKey(UUID workspaceId, UUID projectId) {
        Project project = projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));

        long sequenceNumber = project.getNextIssueNumber();
        project.setNextIssueNumber(sequenceNumber + 1);
        projectRepository.save(project);

        return new GeneratedIssueKey(project, project.getProjectKey() + "-" + sequenceNumber);
    }
}
