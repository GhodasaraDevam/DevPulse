package com.devpulse.backend.outbox.service;

import com.devpulse.backend.outbox.entity.OutboxEvent;
import com.devpulse.backend.outbox.repository.OutboxEventRepository;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records domain events into {@code outbox_events} within the caller's active PostgreSQL transaction.
 */
@Service
public class OutboxEventService {

    private final OutboxEventRepository outboxEventRepository;

    public OutboxEventService(OutboxEventRepository outboxEventRepository) {
        this.outboxEventRepository = outboxEventRepository;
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
        return outboxEventRepository.save(event);
    }
}
