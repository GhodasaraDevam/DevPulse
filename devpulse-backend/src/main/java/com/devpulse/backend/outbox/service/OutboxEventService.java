package com.devpulse.backend.outbox.service;

import com.devpulse.backend.outbox.dto.OutboxEventPersistedSignal;
import com.devpulse.backend.outbox.entity.OutboxEvent;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records domain events into {@code outbox_events} within the caller's active PostgreSQL transaction.
 */
@Service
public class OutboxEventService {

    private final OutboxEventRepository outboxEventRepository;
    private final ApplicationEventPublisher applicationEventPublisher;

    public OutboxEventService(OutboxEventRepository outboxEventRepository) {
        this(outboxEventRepository, null);
    }

    @Autowired
    public OutboxEventService(
            OutboxEventRepository outboxEventRepository,
            ApplicationEventPublisher applicationEventPublisher
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent recordEvent(
            String aggregateType,
            UUID aggregateId,
            String eventType,
            Map<String, Object> payload
    ) {
        return recordEvent(aggregateType, aggregateId, eventType, 1, payload);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent recordEvent(
            String aggregateType,
            UUID aggregateId,
            String eventType,
            int eventVersion,
            Map<String, Object> payload
    ) {
        Map<String, Object> safePayload = payload == null
                ? Collections.emptyMap()
                : new LinkedHashMap<>(payload);

        long aggregateSequence = outboxEventRepository.nextAggregateSequence(aggregateType, aggregateId);

        OutboxEvent event = new OutboxEvent(
                aggregateType,
                aggregateId,
                aggregateSequence,
                eventType,
                eventVersion,
                safePayload,
                Instant.now()
        );
        OutboxEvent saved = outboxEventRepository.save(event);
        if (applicationEventPublisher != null) {
            applicationEventPublisher.publishEvent(new OutboxEventPersistedSignal(saved.getId()));
        }
        return saved;
    }
}
