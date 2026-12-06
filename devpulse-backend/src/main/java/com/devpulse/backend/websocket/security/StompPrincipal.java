package com.devpulse.backend.websocket.security;

import java.security.Principal;
import java.util.UUID;

/**
 * Authenticated STOMP session principal backed by the validated JWT user ID.
 */
public record StompPrincipal(UUID userId) implements Principal {

    @Override
    public String getName() {
        return userId.toString();
    }
}
