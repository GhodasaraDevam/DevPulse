package com.devpulse.backend.defect.dto;

import com.devpulse.backend.defect.entity.DefectEnvironment;
import com.devpulse.backend.defect.entity.DefectPriority;
import com.devpulse.backend.defect.entity.DefectProposedResolutionType;
import com.devpulse.backend.defect.entity.DefectResolutionType;
import com.devpulse.backend.defect.entity.DefectSeverity;
import com.devpulse.backend.defect.entity.DefectStatus;
import com.devpulse.backend.issue.dto.IssueLabelResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Full safe representation of a QA defect including ownership snapshots,
 * separation-of-duties fields, archival state, and optional linked issue reference.
 */
public record DefectResponse(
        UUID id,
        UUID workspaceId,
        UUID projectId,
        String defectKey,
        String title,
        String description,
        String module,
        DefectEnvironment environment,
        String environmentDetails,
        String foundInBuild,
        String fixedInBuild,
        String stepsToReproduce,
        String expectedResult,
        String actualResult,
        DefectSeverity severity,
        DefectPriority priority,
        DefectStatus status,
        DefectResolutionType resolutionType,
        DefectProposedResolutionType proposedResolutionType,
        String resolutionNotes,
        String reopenReason,
        int reopenCount,
        UUID reporterId,
        String reporterNameSnapshot,
        UUID assigneeId,
        UUID qaOwnerId,
        UUID lastResolvedById,
        String lastResolvedByNameSnapshot,
        UUID proposedResolutionById,
        UUID verifiedById,
        String verifiedByNameSnapshot,
        UUID closedById,
        String closedByNameSnapshot,
        UUID duplicateOfDefectId,
        String duplicateOfDefectKey,
        UUID linkedIssueId,
        String linkedIssueKey,
        LocalDate dueDate,
        boolean archived,
        Instant archivedAt,
        UUID archivedById,
        String archiveReason,
        Instant triagedAt,
        Instant startedAt,
        Instant reviewRequestedAt,
        Instant resolvedAt,
        Instant verifiedAt,
        Instant closedAt,
        Instant reopenedAt,
        long version,
        List<IssueLabelResponse> labels,
        Instant createdAt,
        Instant updatedAt
) {
}
