package com.devpulse.backend.outbox.dto;

import java.util.UUID;

/**
 * In-process Spring application event emitted when an outbox event is persisted,
 * allowing {@link com.devpulse.backend.outbox.publisher.OutboxPublisher} to wake
 * immediately after transaction commit when adaptive idle backoff is enabled.
 */
public record OutboxEventPersistedSignal(UUID eventId) {
}
