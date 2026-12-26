package com.devpulse.backend.defect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.devpulse.backend.defect.dto.DefectPageResponse;
import com.devpulse.backend.defect.dto.DefectResponse;
import com.devpulse.backend.defect.entity.DefectEnvironment;
import com.devpulse.backend.defect.entity.DefectPriority;
import com.devpulse.backend.defect.entity.DefectSeverity;
import com.devpulse.backend.defect.entity.DefectStatus;
import com.devpulse.backend.defect.service.DefectExportService;
import com.devpulse.backend.defect.service.DefectService;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

class DefectExportServiceTest {

    @Test
    void escapeCsvCellNeutralizesFormulaInjectionCharacters() {
        assertThat(DefectExportService.escapeCsvCell("=cmd|' /C calc'!A0")).isEqualTo("'=cmd|' /C calc'!A0");
        assertThat(DefectExportService.escapeCsvCell("+1+1")).isEqualTo("'+1+1");
        assertThat(DefectExportService.escapeCsvCell("-10")).isEqualTo("'-10");
        assertThat(DefectExportService.escapeCsvCell("@SUM(A1:A2)")).isEqualTo("'@SUM(A1:A2)");
        assertThat(DefectExportService.escapeCsvCell("hello, \"world\"")).isEqualTo("\"hello, \"\"world\"\"\"");
        assertThat(DefectExportService.escapeCsvCell(null)).isEmpty();
    }

    @Test
    void streamCsvOutputsHeaderAndSanitizedRows() throws Exception {
        DefectService defectService = mock(DefectService.class);
        UUID wsId = UUID.randomUUID();
        UUID projId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();

        DefectResponse row = new DefectResponse(
                UUID.randomUUID(), wsId, projId, "PRJ-DEF-1", "=HYPERLINK(\"bad\")", null, "Auth",
                DefectEnvironment.PROD, null, "1.0.0", null, "Steps", "Exp", "Act",
                DefectSeverity.BLOCKER, DefectPriority.CRITICAL, DefectStatus.NEW,
                null, null, null, null, 0,
                actorId, "Alice", null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, false, null, null, null,
                null, null, null, null, null, null, null, 0L, List.of(),
                Instant.now(), Instant.now()
        );
        when(defectService.listDefects(
                eq(wsId), eq(actorId), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), anyBoolean(), any(), any(), any(), any(), any()
        )).thenReturn(new DefectPageResponse(List.of(row), 0, 100, 1, 1, true, true));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new DefectExportService(defectService).streamCsv(
                out, wsId, actorId, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, false, null, null, null, null, Sort.unsorted()
        );

        String csv = out.toString(StandardCharsets.UTF_8);
        assertThat(csv).startsWith("DefectKey,Title,Status,Severity,Priority");
        assertThat(csv).contains("PRJ-DEF-1,\"'=HYPERLINK(\"\"bad\"\")\",NEW,BLOCKER,CRITICAL");
    }
}
