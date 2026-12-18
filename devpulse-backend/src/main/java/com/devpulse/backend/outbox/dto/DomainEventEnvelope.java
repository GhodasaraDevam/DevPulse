package com.devpulse.backend.outbox.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Versioned domain event envelope published to RabbitMQ.
 */
public record DomainEventEnvelope(
        UUID eventId,
        String eventType,
        int eventVersion,
        String aggregateType,
        UUID aggregateId,
        Instant occurredAt,
        Map<String, Object> payload,
        Long aggregateSequence
) {
    public DomainEventEnvelope(
            UUID eventId,
            String eventType,
            int eventVersion,
            String aggregateType,
            UUID aggregateId,
            Instant occurredAt,
            Map<String, Object> payload
    ) {
        this(eventId, eventType, eventVersion, aggregateType, aggregateId, occurredAt, payload, null);
    }
}
