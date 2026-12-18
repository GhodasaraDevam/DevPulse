package com.devpulse.backend.issue.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.issue.attachment.config.StorageCleanupProperties;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupStatus;
import com.devpulse.backend.issue.attachment.entity.StorageCleanupTask;
import com.devpulse.backend.issue.attachment.repository.StorageCleanupTaskRepository;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageException;
import com.devpulse.backend.issue.attachment.service.AttachmentStorageService;
import com.devpulse.backend.issue.attachment.service.IssueAttachmentNotFoundException;
import com.devpulse.backend.issue.attachment.service.StorageCleanupWorker;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

class StorageCleanupWorkerTest {

    private StorageCleanupTaskRepository taskRepository;
    private AttachmentStorageService storageService;
    private StorageCleanupProperties properties;
    private StorageCleanupWorker worker;

    @BeforeEach
    void setUp() {
        taskRepository = mock(StorageCleanupTaskRepository.class);
        storageService = mock(AttachmentStorageService.class);
        properties = new StorageCleanupProperties();
        properties.setBatchSize(10);
        properties.setMaxAttempts(3);
        properties.setInitialBackoffSeconds(5);
        properties.setMaxBackoffSeconds(60);
        properties.setLockTimeoutSeconds(60);
        properties.setInstanceId("worker-1");

        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {
            }

            @Override
            public void rollback(TransactionStatus status) {
            }
        };

        worker = new StorageCleanupWorker(taskRepository, storageService, properties, txManager);
    }

    @Test
    void successfulDeleteMarksTaskCompleted() throws Exception {
        StorageCleanupTask task = makeProcessingTask(0);
        doNothing().when(storageService).delete(task.getStorageKey());
        when(taskRepository.markCompletedIfOwned(eq(task.getId()), eq(task.getClaimToken()), any(Instant.class)))
                .thenReturn(1);

        boolean result = worker.processClaimedTask(task);

        assertThat(result).isTrue();
        verify(storageService).delete(task.getStorageKey());
        verify(taskRepository).markCompletedIfOwned(eq(task.getId()), eq(task.getClaimToken()), any(Instant.class));
    }

    @Test
    void missingObjectInStorageIsTreatedAsSuccessfulCleanup() throws Exception {
        StorageCleanupTask task = makeProcessingTask(1);
        doThrow(new IssueAttachmentNotFoundException("Not found"))
                .when(storageService).delete(task.getStorageKey());
        when(taskRepository.markCompletedIfOwned(eq(task.getId()), eq(task.getClaimToken()), any(Instant.class)))
                .thenReturn(1);

        boolean result = worker.processClaimedTask(task);

        assertThat(result).isTrue();
        verify(taskRepository).markCompletedIfOwned(eq(task.getId()), eq(task.getClaimToken()), any(Instant.class));
        verify(taskRepository, never()).recordFailureIfOwned(any(), any(), anyInt(), any(), any(), any());
    }

    @Test
    void storageFailureSchedulesRetryWithBackoffAndIncrementsAttempts() throws Exception {
        StorageCleanupTask task = makeProcessingTask(0);
        doThrow(new AttachmentStorageException("MinIO connection refused"))
                .when(storageService).delete(task.getStorageKey());
        when(taskRepository.findByIdForUpdate(task.getId())).thenReturn(Optional.of(task));
        when(taskRepository.recordFailureIfOwned(
                eq(task.getId()),
                eq(task.getClaimToken()),
                eq(1),
                eq(StorageCleanupStatus.PENDING),
                any(Instant.class),
                eq("MinIO connection refused")
        )).thenReturn(1);

        boolean result = worker.processClaimedTask(task);

        assertThat(result).isFalse();
        ArgumentCaptor<Instant> nextAttemptCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(taskRepository).recordFailureIfOwned(
                eq(task.getId()),
                eq(task.getClaimToken()),
                eq(1),
                eq(StorageCleanupStatus.PENDING),
                nextAttemptCaptor.capture(),
                eq("MinIO connection refused")
        );
        assertThat(nextAttemptCaptor.getValue()).isAfter(Instant.now().plusSeconds(3));
    }

    @Test
    void maxAttemptsReachedMarksTaskFailed() throws Exception {
        StorageCleanupTask task = makeProcessingTask(2); // maxAttempts is 3 -> 3rd attempt marks FAILED
        doThrow(new AttachmentStorageException("Timeout"))
                .when(storageService).delete(task.getStorageKey());
        when(taskRepository.findByIdForUpdate(task.getId())).thenReturn(Optional.of(task));
        when(taskRepository.recordFailureIfOwned(
                eq(task.getId()),
                eq(task.getClaimToken()),
                eq(3),
                eq(StorageCleanupStatus.FAILED),
                any(Instant.class),
                eq("Timeout")
        )).thenReturn(1);

        boolean result = worker.processClaimedTask(task);

        assertThat(result).isFalse();
        verify(taskRepository).recordFailureIfOwned(
                eq(task.getId()),
                eq(task.getClaimToken()),
                eq(3),
                eq(StorageCleanupStatus.FAILED),
                any(Instant.class),
                eq("Timeout")
        );
    }

    @Test
    void recoverAbandonedProcessingTasksDelegatesWithLockTimeout() {
        when(taskRepository.recoverAbandonedProcessing(any(Instant.class), any(Instant.class)))
                .thenReturn(2);

        int recovered = worker.recoverAbandonedProcessingTasks();

        assertThat(recovered).isEqualTo(2);
        ArgumentCaptor<Instant> staleBeforeCaptor = ArgumentCaptor.forClass(Instant.class);
        ArgumentCaptor<Instant> nowCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(taskRepository).recoverAbandonedProcessing(staleBeforeCaptor.capture(), nowCaptor.capture());
        long diffSeconds = nowCaptor.getValue().getEpochSecond() - staleBeforeCaptor.getValue().getEpochSecond();
        assertThat(diffSeconds).isEqualTo(60L);
    }

    @Test
    void multipleWorkersCannotClaimTheSameTask() throws Exception {
        StorageCleanupTask pendingTask = new StorageCleanupTask(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "issues/111/key-1"
        );
        setField(pendingTask, "id", UUID.randomUUID());

        when(taskRepository.findEligibleForClaim(any(Instant.class), eq(10)))
                .thenReturn(List.of(pendingTask))
                .thenReturn(List.of());

        List<StorageCleanupTask> worker1Claim = worker.claimNextBatch("worker-1");
        List<StorageCleanupTask> worker2Claim = worker.claimNextBatch("worker-2");

        assertThat(worker1Claim).hasSize(1);
        assertThat(worker1Claim.getFirst().getStatus()).isEqualTo(StorageCleanupStatus.PROCESSING);
        assertThat(worker1Claim.getFirst().getLockedBy()).isEqualTo("worker-1");
        assertThat(worker1Claim.getFirst().getClaimToken()).isNotNull();
        assertThat(worker2Claim).isEmpty();
    }

    @Test
    void staleClaimCannotCompleteOrFailAfterOwnershipChanges() throws Exception {
        StorageCleanupTask staleTask = makeProcessingTask(0);
        UUID newOwnerToken = UUID.randomUUID();

        StorageCleanupTask reclaimedTask = makeProcessingTask(0);
        setField(reclaimedTask, "id", staleTask.getId());
        reclaimedTask.setClaimToken(newOwnerToken);

        // Stale completion returns 0 rows updated
        doNothing().when(storageService).delete(staleTask.getStorageKey());
        when(taskRepository.markCompletedIfOwned(eq(staleTask.getId()), eq(staleTask.getClaimToken()), any(Instant.class)))
                .thenReturn(0);
        assertThat(worker.processClaimedTask(staleTask)).isFalse();

        // Stale failure sees mismatched claimToken and skips recordFailureIfOwned
        when(taskRepository.findByIdForUpdate(staleTask.getId())).thenReturn(Optional.of(reclaimedTask));
        int updated = worker.recordFailureAndScheduleRetry(
                staleTask.getId(),
                staleTask.getClaimToken(),
                new AttachmentStorageException("late error")
        );
        assertThat(updated).isZero();
        verify(taskRepository, never()).recordFailureIfOwned(any(), any(), anyInt(), any(), any(), any());
    }

    private StorageCleanupTask makeProcessingTask(int attempts) throws Exception {
        StorageCleanupTask task = new StorageCleanupTask(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "issues/" + UUID.randomUUID() + "/" + UUID.randomUUID()
        );
        setField(task, "id", UUID.randomUUID());
        task.setStatus(StorageCleanupStatus.PROCESSING);
        task.setAttempts(attempts);
        task.setLockedAt(Instant.now());
        task.setLockedBy("worker-1");
        task.setClaimToken(UUID.randomUUID());
        return task;
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
