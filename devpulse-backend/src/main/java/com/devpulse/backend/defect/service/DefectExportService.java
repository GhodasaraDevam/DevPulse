package com.devpulse.backend.defect.service;

import com.devpulse.backend.defect.dto.DefectPageResponse;
import com.devpulse.backend.defect.dto.DefectResponse;
import com.devpulse.backend.defect.entity.DefectEnvironment;
import com.devpulse.backend.defect.entity.DefectPriority;
import com.devpulse.backend.defect.entity.DefectResolutionType;
import com.devpulse.backend.defect.entity.DefectSeverity;
import com.devpulse.backend.defect.entity.DefectStatus;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

/**
 * Streaming CSV exporter for the Bug Register.
 * Capped at 5,000 rows, paged in batches of 100 to respect Render 512 MB RAM limits,
 * and neutralizes spreadsheet formula injection characters ({@code = + - @ \t \r}).
 */
@Service
public class DefectExportService {

    public static final int MAX_EXPORT_ROWS = 5000;
    private static final int EXPORT_BATCH_SIZE = 100;

    private final DefectService defectService;

    public DefectExportService(DefectService defectService) {
        this.defectService = defectService;
    }

    public void streamCsv(
            OutputStream outputStream,
            UUID workspaceId,
            UUID actorUserId,
            Set<UUID> projectIds,
            Set<DefectStatus> statuses,
            Set<DefectSeverity> severities,
            Set<DefectPriority> priorities,
            Set<DefectEnvironment> environments,
            Set<DefectResolutionType> resolutionTypes,
            Set<String> modules,
            Set<UUID> labelIds,
            UUID reporterId,
            UUID assigneeId,
            UUID qaOwnerId,
            Boolean unassigned,
            String foundInBuild,
            String fixedInBuild,
            Boolean isReopened,
            boolean includeArchived,
            Instant createdFrom,
            Instant createdTo,
            LocalDate dueBefore,
            String search,
            Sort sort
    ) throws IOException {
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(outputStream, StandardCharsets.UTF_8))) {
            writer.write("DefectKey,Title,Status,Severity,Priority,Module,Environment,FoundInBuild,FixedInBuild,"
                    + "ResolutionType,ReopenCount,Reporter,AssigneeId,QaOwnerId,DuplicateOfKey,LinkedIssueKey,"
                    + "Archived,DueDate,CreatedAt,UpdatedAt\n");

            int written = 0;
            int page = 0;
            while (written < MAX_EXPORT_ROWS) {
                DefectPageResponse batch = defectService.listDefects(
                        workspaceId, actorUserId, projectIds, statuses, severities, priorities, environments,
                        resolutionTypes, modules, labelIds, reporterId, assigneeId, qaOwnerId, unassigned,
                        foundInBuild, fixedInBuild, isReopened, includeArchived, createdFrom, createdTo,
                        dueBefore, search, PageRequest.of(page, EXPORT_BATCH_SIZE, sort)
                );

                if (batch.content().isEmpty()) {
                    break;
                }

                for (DefectResponse d : batch.content()) {
                    if (written >= MAX_EXPORT_ROWS) {
                        break;
                    }
                    writer.write(formatRow(d));
                    writer.write('\n');
                    written++;
                }

                if (batch.last()) {
                    break;
                }
                page++;
            }
            writer.flush();
        }
    }

    /**
     * Escapes CSV quotes/newlines and prefixes potential spreadsheet formula characters with {@code '}.
     */
    public static String escapeCsvCell(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw;
        if (!value.isEmpty()) {
            char first = value.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                value = "'" + value;
            }
        }
        boolean needsQuotes = value.indexOf(',') >= 0
                || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0;
        if (needsQuotes) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private String formatRow(DefectResponse d) {
        return String.join(",",
                escapeCsvCell(d.defectKey()),
                escapeCsvCell(d.title()),
                escapeCsvCell(d.status().name()),
                escapeCsvCell(d.severity().name()),
                escapeCsvCell(d.priority().name()),
                escapeCsvCell(d.module()),
                escapeCsvCell(d.environment() != null ? d.environment().name() : null),
                escapeCsvCell(d.foundInBuild()),
                escapeCsvCell(d.fixedInBuild()),
                escapeCsvCell(d.resolutionType() != null ? d.resolutionType().name() : null),
                String.valueOf(d.reopenCount()),
                escapeCsvCell(d.reporterNameSnapshot()),
                escapeCsvCell(d.assigneeId() != null ? d.assigneeId().toString() : null),
                escapeCsvCell(d.qaOwnerId() != null ? d.qaOwnerId().toString() : null),
                escapeCsvCell(d.duplicateOfDefectKey()),
                escapeCsvCell(d.linkedIssueKey()),
                String.valueOf(d.archived()),
                escapeCsvCell(d.dueDate() != null ? d.dueDate().toString() : null),
                escapeCsvCell(d.createdAt() != null ? d.createdAt().toString() : null),
                escapeCsvCell(d.updatedAt() != null ? d.updatedAt().toString() : null)
        );
    }
}
