package com.devpulse.backend.outbox.publisher;

import com.devpulse.backend.outbox.config.OutboxProperties;
import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import com.devpulse.backend.outbox.dto.OutboxEventPersistedSignal;
import com.devpulse.backend.outbox.entity.OutboxEvent;
import com.devpulse.backend.outbox.entity.OutboxStatus;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.connection.CorrelationData.Confirm;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Scheduled outbox publisher providing at-least-once RabbitMQ delivery using PostgreSQL
 * {@code FOR UPDATE SKIP LOCKED} batch claiming, short transactions, mandatory routing,
 * and publisher confirmations.
 *
 * <p>At-least-once semantics: if the process crashes after RabbitMQ confirms a message
 * but before PostgreSQL marks the outbox row {@code PUBLISHED}, the row will be recovered
 * and re-published with the same {@code eventId} (and RabbitMQ {@code messageId}).
 * Downstream consumers must therefore be idempotent on {@code eventId}.
 */
@Component
public class OutboxPublisher implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int MAX_ERROR_LENGTH = 2000;

    private final OutboxEventRepository outboxEventRepository;
    private final RabbitTemplate rabbitTemplate;
    private final OutboxProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final Counter publishedCounter;
    private final Counter failedCounter;
    private final AtomicInteger consecutiveEmptyPolls = new AtomicInteger(0);
    private final AtomicLong nextPollDueMs = new AtomicLong(0);
    private final ExecutorService wakeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "outbox-after-commit-wake");
        t.setDaemon(true);
        return t;
    });

    public OutboxPublisher(
            OutboxEventRepository outboxEventRepository,
            RabbitTemplate rabbitTemplate,
            OutboxProperties properties,
            PlatformTransactionManager transactionManager,
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        MeterRegistry registry = meterRegistryProvider.getIfAvailable();
        this.publishedCounter = registry != null
                ? Counter.builder("devpulse.outbox.published")
                        .description("Total outbox events confirmed by RabbitMQ")
                        .register(registry)
                : null;
        this.failedCounter = registry != null
                ? Counter.builder("devpulse.outbox.failed")
                        .description("Total outbox publish attempts that failed")
                        .register(registry)
                : null;
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:2000}")
    public void scheduledPublish() {
        if (!properties.isEnabled()) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        if (properties.isAdaptiveIdleBackoffEnabled() && nowMs < nextPollDueMs.get()) {
            return;
        }
        int published = publishPendingBatch();
        if (properties.isAdaptiveIdleBackoffEnabled()) {
            if (published > 0) {
                resetIdleBackoff();
            } else {
                int emptyCount = consecutiveEmptyPolls.incrementAndGet();
                long shift = Math.min(emptyCount - 1, 20);
                long baseMs = Math.max(properties.getPollIntervalMs(), 100L);
                long maxMs = Math.max(properties.getMaxIdlePollIntervalMs(), baseMs);
                long delayMs = Math.min(baseMs << shift, maxMs);
                nextPollDueMs.set(System.currentTimeMillis() + delayMs);
            }
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOutboxEventCommitted(OutboxEventPersistedSignal signal) {
        if (!properties.isEnabled() || !properties.isAdaptiveIdleBackoffEnabled()) {
            return;
        }
        resetIdleBackoff();
        wakeExecutor.execute(() -> {
            try {
                publishPendingBatch();
            } catch (Exception ex) {
                log.debug("After-commit outbox wakeup deferred to scheduled poll: {}", ex.getMessage());
            }
        });
    }

    public void resetIdleBackoff() {
        consecutiveEmptyPolls.set(0);
        nextPollDueMs.set(0);
    }

    public int getConsecutiveEmptyPolls() {
        return consecutiveEmptyPolls.get();
    }

    @Override
    public void destroy() {
        wakeExecutor.shutdownNow();
    }

    @Scheduled(fixedDelayString = "${app.outbox.recovery-interval-ms:30000}")
    public void scheduledRecovery() {
        if (!properties.isEnabled()) {
            return;
        }
        recoverAbandonedProcessingEvents();
    }

    public int publishPendingBatch() {
        List<OutboxEvent> claimed = claimNextBatch(properties.getInstanceId());
        int publishedCount = 0;
        for (OutboxEvent event : claimed) {
            if (publishSingleEvent(event, properties.getExchange())) {
                publishedCount++;
            }
        }
        return publishedCount;
    }

    public int recoverAbandonedProcessingEvents() {
        Instant now = Instant.now();
        Instant staleBefore = now.minusSeconds(properties.getLockTimeoutSeconds());
        Integer recovered = transactionTemplate.execute(status ->
                outboxEventRepository.recoverAbandonedProcessing(staleBefore, now)
        );
        int count = recovered != null ? recovered : 0;
        if (count > 0) {
            log.warn("Recovered {} abandoned PROCESSING outbox event(s)", count);
        }
        return count;
    }

    public List<OutboxEvent> claimNextBatch(String lockOwner) {
        return transactionTemplate.execute(status -> {
            Instant now = Instant.now();
            List<OutboxEvent> eligible = outboxEventRepository.findEligibleForClaim(now, properties.getBatchSize());
            for (OutboxEvent event : eligible) {
                event.setStatus(OutboxStatus.PROCESSING);
                event.setLockedAt(now);
                event.setLockedBy(lockOwner);
            }
            if (!eligible.isEmpty()) {
                outboxEventRepository.saveAllAndFlush(eligible);
            }
            return eligible;
        });
    }

    public boolean publishSingleEvent(OutboxEvent event, String targetExchange) {
        DomainEventEnvelope envelope = new DomainEventEnvelope(
                event.getId(),
                event.getEventType(),
                event.getEventVersion(),
                event.getAggregateType(),
                event.getAggregateId(),
                event.getOccurredAt(),
                event.getPayload(),
                event.getAggregateSequence()
        );

        String routingKey = buildRoutingKey(event.getAggregateType(), event.getEventType());
        CorrelationData correlationData = new CorrelationData(event.getId().toString());

        try {
            rabbitTemplate.convertAndSend(
                    targetExchange,
                    routingKey,
                    envelope,
                    message -> {
                        MessageProperties props = message.getMessageProperties();
                        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        props.setMessageId(event.getId().toString());
                        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
                        props.setHeader("eventId", event.getId().toString());
                        props.setHeader("eventType", event.getEventType());
                        props.setHeader("aggregateType", event.getAggregateType());
                        props.setHeader("aggregateId", event.getAggregateId().toString());
                        props.setHeader("eventVersion", event.getEventVersion());
                        if (event.getAggregateSequence() != null) {
                            props.setHeader("aggregateSequence", event.getAggregateSequence());
                        }
                        String requestId = MDC.get("requestId");
                        if (requestId != null && !requestId.isBlank()) {
                            props.setHeader("requestId", requestId);
                        }
                        return message;
                    },
                    correlationData
            );

            Confirm confirm = correlationData.getFuture()
                    .get(properties.getConfirmTimeoutSeconds(), TimeUnit.SECONDS);

            if (correlationData.getReturned() != null) {
                String replyText = correlationData.getReturned().getReplyText();
                markPublishFailure(event.getId(), "Unroutable message returned by broker: " + replyText);
                return false;
            }
            if (confirm == null || !confirm.isAck()) {
                String reason = confirm != null ? confirm.getReason() : "null confirm";
                markPublishFailure(event.getId(), "Broker nack received: " + reason);
                return false;
            }

            markPublished(event.getId());
            if (publishedCounter != null) {
                publishedCounter.increment();
            }
            return true;
        } catch (Exception ex) {
            markPublishFailure(event.getId(), ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
            return false;
        }
    }

    private void markPublished(UUID eventId) {
        transactionTemplate.executeWithoutResult(status ->
                outboxEventRepository.findById(eventId).ifPresent(event -> {
                    event.setStatus(OutboxStatus.PUBLISHED);
                    event.setPublishedAt(Instant.now());
                    event.setLockedAt(null);
                    event.setLockedBy(null);
                    event.setLastError(null);
                    outboxEventRepository.saveAndFlush(event);
                })
        );
    }

    private void markPublishFailure(UUID eventId, String rawError) {
        if (failedCounter != null) {
            failedCounter.increment();
        }
        String sanitized = sanitizeError(rawError);
        log.warn("Outbox event {} publish failed: {}", eventId, sanitized);

        transactionTemplate.executeWithoutResult(status ->
                outboxEventRepository.findById(eventId).ifPresent(event -> {
                    int nextAttempts = event.getAttempts() + 1;
                    event.setAttempts(nextAttempts);
                    event.setLockedAt(null);
                    event.setLockedBy(null);
                    event.setLastError(sanitized);

                    if (nextAttempts >= properties.getMaxAttempts()) {
                        event.setStatus(OutboxStatus.FAILED);
                    } else {
                        event.setStatus(OutboxStatus.PENDING);
                        long backoffSeconds = calculateBackoffSeconds(nextAttempts);
                        event.setNextAttemptAt(Instant.now().plusSeconds(backoffSeconds));
                    }
                    outboxEventRepository.saveAndFlush(event);
                })
        );
    }

    private long calculateBackoffSeconds(int attempt) {
        long multiplier = 1L << Math.min(attempt - 1, 20);
        long delay = properties.getInitialBackoffSeconds() * multiplier;
        return Math.min(delay, properties.getMaxBackoffSeconds());
    }

    public static String buildRoutingKey(String aggregateType, String eventType) {
        return "devpulse." + aggregateType + "." + eventType;
    }

    private String sanitizeError(String error) {
        if (error == null || error.isBlank()) {
            return "Unknown publish failure";
        }
        String singleLine = error.replaceAll("[\\r\\n]+", " ").trim();
        if (singleLine.length() > MAX_ERROR_LENGTH) {
            return singleLine.substring(0, MAX_ERROR_LENGTH);
        }
        return singleLine;
    }
}
