package com.devpulse.backend.defect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.defect.entity.Defect;
import com.devpulse.backend.defect.entity.DefectActivity;
import com.devpulse.backend.defect.entity.DefectActivityType;
import com.devpulse.backend.defect.entity.DefectEnvironment;
import com.devpulse.backend.defect.entity.DefectPriority;
import com.devpulse.backend.defect.entity.DefectSeverity;
import com.devpulse.backend.defect.entity.DefectStatus;
import com.devpulse.backend.defect.repository.DefectActivityRepository;
import com.devpulse.backend.defect.service.DefectActivityService;
import com.devpulse.backend.defect.service.DefectKeyGeneratorService;
import com.devpulse.backend.defect.service.DefectKeyGeneratorService.GeneratedDefectKey;
import com.devpulse.backend.project.entity.Project;
import com.devpulse.backend.project.entity.ProjectStatus;
import com.devpulse.backend.project.repository.ProjectRepository;
import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.workspace.entity.Workspace;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class DefectFoundationTest {

    @Test
    void severityAndPriorityEnumsMatchApprovedValuesIndependently() {
        assertThat(Arrays.stream(DefectSeverity.values()).map(Enum::name))
                .containsExactly("BLOCKER", "CRITICAL", "MAJOR", "MINOR", "TRIVIAL");
        assertThat(Arrays.stream(DefectPriority.values()).map(Enum::name))
                .containsExactly("CRITICAL", "HIGH", "MEDIUM", "LOW");
    }

    @Test
    void defectStatusIncludesPendingQaReview() {
        assertThat(DefectStatus.values()).contains(DefectStatus.PENDING_QA_REVIEW);
    }

    @Test
    void keyGeneratorProducesSequentialProjectScopedDefectKeys() {
        ProjectRepository projectRepository = mock(ProjectRepository.class);
        UUID workspaceId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        User owner = new User("Owner", "owner@devpulse.local", "hash");
        Workspace workspace = new Workspace("WS", "ws", null, owner);
        Project project = new Project(workspace, "Core", "CORE", null, ProjectStatus.ACTIVE, owner);

        when(projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId))
                .thenReturn(Optional.of(project));

        DefectKeyGeneratorService generator = new DefectKeyGeneratorService(projectRepository);
        GeneratedDefectKey first = generator.generateNextDefectKey(workspaceId, projectId);
        GeneratedDefectKey second = generator.generateNextDefectKey(workspaceId, projectId);

        assertThat(first.defectKey()).isEqualTo("CORE-DEF-1");
        assertThat(second.defectKey()).isEqualTo("CORE-DEF-2");
        assertThat(project.getNextDefectNumber()).isEqualTo(3L);
    }

    @Test
    void defectActivityServiceCapturesActorRoleAndRequestIdSnapshots() {
        DefectActivityRepository repository = mock(DefectActivityRepository.class);
        when(repository.save(any(DefectActivity.class))).thenAnswer(inv -> inv.getArgument(0));
        DefectActivityService service = new DefectActivityService(repository);

        User reporter = new User("QA Reporter", "qa@devpulse.local", "hash");
        Workspace workspace = new Workspace("WS", "ws", null, reporter);
        Project project = new Project(workspace, "Core", "CORE", null, ProjectStatus.ACTIVE, reporter);
        Defect defect = new Defect(
                workspace,
                project,
                "CORE-DEF-1",
                "Login returns 500",
                "Reproducible on staging",
                "Auth",
                DefectEnvironment.STAGING,
                "Chrome 130",
                "1.4.0",
                "1. Open login 2. Submit",
                "200 OK",
                "500 Internal Server Error",
                DefectSeverity.BLOCKER,
                DefectPriority.HIGH,
                reporter,
                reporter.getFullName(),
                null,
                null,
                null,
                null
        );

        assertThat(defect.getStatus()).isEqualTo(DefectStatus.NEW);
        assertThat(defect.getReopenCount()).isZero();
        assertThat(defect.isArchived()).isFalse();
        assertThat(defect.getVersion()).isZero();
        assertThat(defect.getLinkedIssue()).isNull();

        MDC.put("requestId", "req-qa-123");
        try {
            DefectActivity activity = service.recordActivity(
                    defect,
                    reporter,
                    "QA",
                    DefectActivityType.DEFECT_CREATED,
                    null,
                    null,
                    Map.of("status", "NEW"),
                    null,
                    "created defect CORE-DEF-1",
                    Map.of("severity", "BLOCKER")
            );

            assertThat(activity.getActorNameSnapshot()).isEqualTo("QA Reporter");
            assertThat(activity.getActorRoleSnapshot()).isEqualTo("QA");
            assertThat(activity.getRequestId()).isEqualTo("req-qa-123");
            verify(repository).save(activity);
        } finally {
            MDC.remove("requestId");
        }
    }
}
