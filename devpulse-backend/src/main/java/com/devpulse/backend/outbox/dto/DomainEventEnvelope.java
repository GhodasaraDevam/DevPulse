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
        Map<String, Object> payload
) {
}
