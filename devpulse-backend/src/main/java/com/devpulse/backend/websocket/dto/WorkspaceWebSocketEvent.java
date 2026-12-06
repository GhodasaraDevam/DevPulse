package com.devpulse.backend.websocket.dto;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Sanitized real-time domain event payload broadcast to authorized workspace STOMP subscribers.
 *
 * <p>At-least-once delivery: because the upstream transactional outbox guarantees at-least-once
 * publishing, WebSocket clients may occasionally receive duplicate events and should deduplicate
 * using {@code eventId}.
 */
public record WorkspaceWebSocketEvent(
        UUID eventId,
        String eventType,
        int eventVersion,
        String aggregateType,
        UUID aggregateId,
        UUID workspaceId,
        Instant occurredAt,
        Map<String, Object> payload
) {

    private static final Set<String> FORBIDDEN_KEYS = Set.of(
            "storageKey",
            "password",
            "passwordHash",
            "token",
            "accessToken",
            "refreshToken",
            "secret",
            "secretKey",
            "accessKey",
            "credentials"
    );

    public static Map<String, Object> sanitizePayload(Map<String, Object> rawPayload) {
        if (rawPayload == null || rawPayload.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Object> sanitized = new LinkedHashMap<>();
        rawPayload.forEach((key, value) -> {
            if (key != null && !FORBIDDEN_KEYS.contains(key)) {
                sanitized.put(key, value);
            }
        });
        return Collections.unmodifiableMap(sanitized);
    }
}
