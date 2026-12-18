package com.devpulse.backend.outbox.publisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.devpulse.backend.issue.attachment.config.AttachmentProperties;
import com.devpulse.backend.issue.attachment.config.AttachmentStorageConfig;
import com.devpulse.backend.outbox.config.OutboxProperties;
import com.devpulse.backend.outbox.dto.OutboxEventPersistedSignal;
import com.devpulse.backend.outbox.entity.OutboxEvent;
import com.devpulse.backend.outbox.entity.OutboxStatus;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import software.amazon.awssdk.services.s3.S3Client;

class OutboxPublisherFreeTierTest {

    @SuppressWarnings("unchecked")
    private static OutboxPublisher createPublisher(
            OutboxEventRepository repo,
            RabbitTemplate rabbitTemplate,
            OutboxProperties props
    ) {
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        ObjectProvider<MeterRegistry> meterProvider = mock(ObjectProvider.class);
        when(meterProvider.getIfAvailable()).thenReturn(null);
        return new OutboxPublisher(repo, rabbitTemplate, props, txManager, meterProvider);
    }

    private static OutboxEvent sampleEvent(UUID id, long seq) {
        OutboxEvent event = new OutboxEvent(
                "ISSUE",
                UUID.randomUUID(),
                seq,
                "ISSUE_CREATED",
                1,
                Map.of("title", "QA"),
                Instant.now()
        );
        try {
            var idField = OutboxEvent.class.getDeclaredField("id");
            idField.setAccessible(true);
            idField.set(event, id);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return event;
    }

    @Test
    void adaptiveIdleBackoffSkipsRedundantPollsAndResetsOnCommitSignal() {
        OutboxEventRepository repo = mock(OutboxEventRepository.class);
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        when(repo.findEligibleForClaim(any(), anyInt())).thenReturn(Collections.emptyList());

        OutboxProperties props = new OutboxProperties();
        props.setEnabled(true);
        props.setAdaptiveIdleBackoffEnabled(true);
        props.setPollIntervalMs(5000);
        props.setMaxIdlePollIntervalMs(360000);

        OutboxPublisher publisher = createPublisher(repo, rabbitTemplate, props);
        try {
            publisher.scheduledPublish();
            assertThat(publisher.getConsecutiveEmptyPolls()).isEqualTo(1);
            verify(repo, times(1)).findEligibleForClaim(any(), anyInt());

            // Immediate second poll is skipped without hitting Neon DB
            publisher.scheduledPublish();
            assertThat(publisher.getConsecutiveEmptyPolls()).isEqualTo(1);
            verify(repo, times(1)).findEligibleForClaim(any(), anyInt());

            // Commit signal resets backoff immediately
            publisher.onOutboxEventCommitted(new OutboxEventPersistedSignal(UUID.randomUUID()));
            assertThat(publisher.getConsecutiveEmptyPolls()).isZero();
        } finally {
            publisher.destroy();
        }
    }

    @Test
    void dbRemainsAuthoritativeAcrossMissedSignalAndTemporaryRabbitMqOutage() {
        OutboxEventRepository repo = mock(OutboxEventRepository.class);
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        OutboxEvent pendingEvent = sampleEvent(UUID.randomUUID(), 1L);

        // Simulate missed in-memory signal (process restart) + temporary RabbitMQ failure, then recovery
        when(repo.findEligibleForClaim(any(), anyInt()))
                .thenReturn(List.of(pendingEvent))
                .thenReturn(List.of(pendingEvent));
        when(repo.findById(pendingEvent.getId())).thenReturn(Optional.of(pendingEvent));
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        doThrow(new RuntimeException("RabbitMQ temporarily unavailable"))
                .doAnswer(inv -> {
                    CorrelationData cd = inv.getArgument(4);
                    cd.getFuture().complete(new CorrelationData.Confirm(true, null));
                    return null;
                })
                .when(rabbitTemplate)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));

        OutboxProperties props = new OutboxProperties();
        props.setEnabled(true);
        props.setAdaptiveIdleBackoffEnabled(true);

        OutboxPublisher publisher = createPublisher(repo, rabbitTemplate, props);
        try {
            // 1. RabbitMQ down -> fails safely, schedules retry (stays PENDING)
            int firstAttempt = publisher.publishPendingBatch();
            assertThat(firstAttempt).isZero();
            assertThat(pendingEvent.getStatus()).isEqualTo(OutboxStatus.PENDING);
            assertThat(pendingEvent.getAttempts()).isEqualTo(1);

            // 2. RabbitMQ recovers -> scheduled poll publishes without needing a new signal
            publisher.scheduledPublish();
            assertThat(pendingEvent.getStatus()).isEqualTo(OutboxStatus.PUBLISHED);
            assertThat(publisher.getConsecutiveEmptyPolls()).isZero();
            verify(rabbitTemplate, times(2))
                    .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));
        } finally {
            publisher.destroy();
        }
    }

    @Test
    void duplicateSignalDeliveryClaimsEventOnce() {
        OutboxEventRepository repo = mock(OutboxEventRepository.class);
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        OutboxEvent event = sampleEvent(UUID.randomUUID(), 2L);

        // First claim returns event; duplicate/concurrent claim returns empty (SKIP LOCKED)
        when(repo.findEligibleForClaim(any(), anyInt()))
                .thenReturn(List.of(event))
                .thenReturn(Collections.emptyList());
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        org.mockito.Mockito.doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(4);
            CompletableFuture<CorrelationData.Confirm> fut = cd.getFuture();
            fut.complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(
                anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));

        OutboxProperties props = new OutboxProperties();
        props.setEnabled(true);
        props.setAdaptiveIdleBackoffEnabled(true);

        OutboxPublisher publisher = createPublisher(repo, rabbitTemplate, props);
        try {
            assertThat(publisher.publishPendingBatch()).isEqualTo(1);
            assertThat(publisher.publishPendingBatch()).isZero();
            verify(rabbitTemplate, times(1))
                    .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class), any(CorrelationData.class));
        } finally {
            publisher.destroy();
        }
    }

    @Test
    void attachmentStorageConfigSupportsCustomBackblazeB2RegionAndEndpoint() {
        AttachmentProperties props = new AttachmentProperties();
        props.setEndpoint("https://s3.eu-central-003.backblazeb2.com");
        props.setRegion("eu-central-003");
        props.setBucket("devpulse-prod-attachments");
        props.setAccessKey("b2-key-id");
        props.setSecretKey("b2-app-key");

        AttachmentStorageConfig config = new AttachmentStorageConfig();
        try (S3Client client = config.s3Client(props)) {
            assertThat(client.serviceClientConfiguration().region().id()).isEqualTo("eu-central-003");
            assertThat(client.serviceClientConfiguration().endpointOverride())
                    .hasValue(java.net.URI.create("https://s3.eu-central-003.backblazeb2.com"));
        }
    }
}
