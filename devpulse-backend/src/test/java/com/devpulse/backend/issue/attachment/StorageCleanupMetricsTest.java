package com.devpulse.backend.issue.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.devpulse.backend.issue.attachment.config.StorageCleanupProperties;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupTask;
import com.devpulse.backend.issue.attachment.repository.IssueAttachmentRepository;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageException;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService;
import com.devpulse.backend.issue.attachment.service.StorageCleanupMetrics;
import com.devpulse.backend.issue.attachment.service.StorageCleanupWorker;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

class StorageCleanupMetricsTest {

    @Test
    void recordsLowCardinalityMetersForStatusCompletedRetryFailedAndDuration() throws Exception {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        StorageCleanupTaskRepository taskRepo = mock(StorageCleanupTaskRepository.class);
        IssueAttachmentRepository attRepo = mock(IssueAttachmentRepository.class);
        AttachmentStorageService storageService = mock(AttachmentStorageService.class);

        when(taskRepo.countByStatus(StorageCleanupStatus.PENDING)).thenReturn(3L);
        when(taskRepo.countByStatus(StorageCleanupStatus.PROCESSING)).thenReturn(1L);
        when(taskRepo.countByStatus(StorageCleanupStatus.COMPLETED)).thenReturn(10L);
        when(taskRepo.countByStatus(StorageCleanupStatus.FAILED)).thenReturn(2L);
        when(taskRepo.findOldestCreatedAtByStatus(StorageCleanupStatus.PENDING))
                .thenReturn(Optional.of(Instant.now().minusSeconds(45)));
        when(attRepo.countPendingDeletion()).thenReturn(4L);
        when(attRepo.findOldestPendingDeletionCreatedAt())
                .thenReturn(Optional.of(Instant.now().minusSeconds(90)));

        StorageCleanupMetrics metrics = new StorageCleanupMetrics(providerOf(registry), taskRepo, attRepo);

        Gauge pendingGauge = registry.find("devpulse.storage.cleanup.tasks").tag("status", "PENDING").gauge();
        Gauge failedGauge = registry.find("devpulse.storage.cleanup.tasks").tag("status", "FAILED").gauge();
        Gauge pendingDeletionGauge = registry.find("devpulse.attachments.pending_deletion.count").gauge();
        assertThat(pendingGauge).isNotNull();
        assertThat(pendingGauge.value()).isEqualTo(3.0);
        assertThat(failedGauge).isNotNull();
        assertThat(failedGauge.value()).isEqualTo(2.0);
        assertThat(pendingDeletionGauge).isNotNull();
        assertThat(pendingDeletionGauge.value()).isEqualTo(4.0);

        StorageCleanupProperties props = new StorageCleanupProperties();
        props.setMaxAttempts(2);
        StorageCleanupWorker worker = new StorageCleanupWorker(
                taskRepo, storageService, props, noOpTxManager(), metrics
        );

        UUID taskId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();
        StorageCleanupTask task = new StorageCleanupTask(UUID.randomUUID(), UUID.randomUUID(), "issues/1/abc");
        setUuid(task, taskId);
        task.setStatus(StorageCleanupStatus.PROCESSING);
        task.setClaimToken(claimToken);

        // 1. Success increments completed counter and timer
        doNothing().when(storageService).delete("issues/1/abc");
        when(taskRepo.markCompletedIfOwned(eq(taskId), eq(claimToken), any())).thenReturn(1);
        assertThat(worker.processClaimedTask(task)).isTrue();

        Counter completed = registry.find("devpulse.storage.cleanup.completed.total").counter();
        Timer duration = registry.find("devpulse.storage.cleanup.duration").timer();
        assertThat(completed).isNotNull();
        assertThat(completed.count()).isEqualTo(1.0);
        assertThat(duration).isNotNull();
        assertThat(duration.count()).isEqualTo(1L);

        // 2. Worker retry (attempt 1 of 2) increments retry counter
        when(taskRepo.findByIdForUpdate(taskId)).thenReturn(Optional.of(task));
        when(taskRepo.recordFailureIfOwned(eq(taskId), eq(claimToken), eq(1), eq(StorageCleanupStatus.PENDING), any(), anyString()))
                .thenReturn(1);
        doThrow(new AttachmentStorageException("boom")).when(storageService).delete("issues/1/abc");
        assertThat(worker.processClaimedTask(task)).isFalse();

        Counter workerRetry = registry.find("devpulse.storage.cleanup.retry.total").tag("source", "worker").counter();
        assertThat(workerRetry).isNotNull();
        assertThat(workerRetry.count()).isEqualTo(1.0);

        // 3. Terminal failure (attempt 2 of 2) increments failed counter
        task.setAttempts(1);
        when(taskRepo.recordFailureIfOwned(eq(taskId), eq(claimToken), eq(2), eq(StorageCleanupStatus.FAILED), any(), anyString()))
                .thenReturn(1);
        assertThat(worker.processClaimedTask(task)).isFalse();

        Counter terminalFailed = registry.find("devpulse.storage.cleanup.failed.total").counter();
        assertThat(terminalFailed).isNotNull();
        assertThat(terminalFailed.count()).isEqualTo(1.0);

        // 4. Verify zero high-cardinality tags across all meters
        for (Meter meter : registry.getMeters()) {
            for (Tag tag : meter.getId().getTags()) {
                assertThat(tag.getKey()).isIn("status", "source", "operation");
            }
        }
    }

    @Test
    void metricRecordingFailureDoesNotBreakStorageCleanup() throws Exception {
        MeterRegistry brokenRegistry = mock(MeterRegistry.class);
        when(brokenRegistry.config()).thenThrow(new RuntimeException("Metrics registry down"));
        StorageCleanupTaskRepository taskRepo = mock(StorageCleanupTaskRepository.class);
        IssueAttachmentRepository attRepo = mock(IssueAttachmentRepository.class);
        AttachmentStorageService storageService = mock(AttachmentStorageService.class);

        StorageCleanupMetrics metrics = new StorageCleanupMetrics(providerOf(null), taskRepo, attRepo);
        StorageCleanupMetrics spyMetrics = mock(StorageCleanupMetrics.class);
        doThrow(new RuntimeException("Metrics failure")).when(spyMetrics).recordCleanupSuccess();
        doThrow(new RuntimeException("Metrics failure")).when(spyMetrics).recordCleanupDuration(any(Long.class));

        StorageCleanupWorker worker = new StorageCleanupWorker(
                taskRepo, storageService, new StorageCleanupProperties(), noOpTxManager(), metrics
        );

        UUID taskId = UUID.randomUUID();
        UUID claimToken = UUID.randomUUID();
        StorageCleanupTask task = new StorageCleanupTask(UUID.randomUUID(), UUID.randomUUID(), "issues/1/safe");
        setUuid(task, taskId);
        task.setStatus(StorageCleanupStatus.PROCESSING);
        task.setClaimToken(claimToken);

        doNothing().when(storageService).delete("issues/1/safe");
        when(taskRepo.markCompletedIfOwned(eq(taskId), eq(claimToken), any())).thenReturn(1);
        assertThat(worker.processClaimedTask(task)).isTrue();
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<MeterRegistry> providerOf(MeterRegistry registry) {
        ObjectProvider<MeterRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(registry);
        return provider;
    }

    private static PlatformTransactionManager noOpTxManager() {
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        return tx;
    }

    private static void setUuid(StorageCleanupTask target, UUID id) throws Exception {
        Field f = StorageCleanupTask.class.getDeclaredField("id");
        f.setAccessible(true);
        f.set(target, id);
    }
}
