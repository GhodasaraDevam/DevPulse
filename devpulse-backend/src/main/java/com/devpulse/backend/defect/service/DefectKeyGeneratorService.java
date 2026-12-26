package com.devpulse.backend.defect.service;

import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.project.service.ProjectNotFoundException;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Generates unique, sequential project-scoped defect keys ({@code {PROJECT_KEY}-DEF-{N}})
 * using a pessimistic lock on the parent {@link Project} row to serialize concurrent creation.
 */
@Service
public class DefectKeyGeneratorService {

    private final ProjectRepository projectRepository;

    public DefectKeyGeneratorService(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    public record GeneratedDefectKey(Project project, String defectKey) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public GeneratedDefectKey generateNextDefectKey(UUID workspaceId, UUID projectId) {
        Project project = projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
                .orElseThrow(() -> new ProjectNotFoundException("Project not found"));

        long sequenceNumber = project.getNextDefectNumber();
        project.setNextDefectNumber(sequenceNumber + 1);
        projectRepository.save(project);

        return new GeneratedDefectKey(project, project.getProjectKey() + "-DEF-" + sequenceNumber);
    }
}
