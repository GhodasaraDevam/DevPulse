package com.devpulse.backend.websocket.security;

import com.devpulse.backend.user.entity.User;
import com.devpulse.backend.user.repository.UserRepository;
import com.devpulse.backend.workspace.service.WorkspaceAuthorizationService;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

/**
 * Enforces JWT authentication on STOMP CONNECT, workspace-scoped membership authorization
 * on STOMP SUBSCRIBE, and session lifecycle cleanup on DISCONNECT.
 */
@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StompAuthChannelInterceptor.class);
    private static final String USER_NOTIFICATIONS_TOPIC = "/user/queue/notifications";
    private static final Pattern WORKSPACE_EVENTS_TOPIC = Pattern.compile(
            "^/topic/workspaces/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})/events$"
    );

    private final JwtDecoder jwtDecoder;
    private final UserRepository userRepository;
    private final WorkspaceAuthorizationService authorizationService;
    private final Map<String, UUID> activeSessions = new ConcurrentHashMap<>();

    public StompAuthChannelInterceptor(
            JwtDecoder jwtDecoder,
            UserRepository userRepository,
            WorkspaceAuthorizationService authorizationService
    ) {
        this.jwtDecoder = jwtDecoder;
        this.userRepository = userRepository;
        this.authorizationService = authorizationService;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        StompCommand command = accessor.getCommand();
        switch (command) {
            case CONNECT -> handleConnect(accessor);
            case SUBSCRIBE -> handleSubscribe(accessor);
            case SEND -> handleSend(accessor);
            case DISCONNECT -> handleDisconnect(accessor);
            default -> {
            }
        }
        return message;
    }

    private void handleConnect(StompHeaderAccessor accessor) {
        String authHeader = accessor.getFirstNativeHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            log.warn("WebSocket STOMP CONNECT rejected: missing Bearer Authorization header");
            throw new MessageDeliveryException("Authentication required");
        }

        String token = authHeader.substring("Bearer ".length()).trim();
        if (token.isEmpty()) {
            log.warn("WebSocket STOMP CONNECT rejected: empty Bearer token");
            throw new MessageDeliveryException("Authentication required");
        }

        UUID userId;
        try {
            Jwt jwt = jwtDecoder.decode(token);
            String subject = jwt.getSubject();
            if (subject == null || subject.isBlank()) {
                log.warn("WebSocket STOMP CONNECT rejected: missing JWT subject");
                throw new MessageDeliveryException("Invalid authentication token");
            }
            userId = UUID.fromString(subject);
        } catch (JwtException | IllegalArgumentException ex) {
            log.warn("WebSocket STOMP CONNECT rejected: invalid or expired JWT");
            throw new MessageDeliveryException("Invalid authentication token");
        }

        boolean activeUser = userRepository.findById(userId)
                .filter(User::isActive)
                .isPresent();
        if (!activeUser) {
            log.warn("WebSocket STOMP CONNECT rejected: inactive or unknown user");
            throw new MessageDeliveryException("Authentication required");
        }

        accessor.setUser(new StompPrincipal(userId));
        String sessionId = accessor.getSessionId();
        if (sessionId != null) {
            activeSessions.put(sessionId, userId);
        }
        log.debug("WebSocket STOMP CONNECT accepted for userId={}, activeSessions={}", userId, activeSessions.size());
    }

    private void handleSubscribe(StompHeaderAccessor accessor) {
        if (!(accessor.getUser() instanceof StompPrincipal principal)) {
            log.warn("WebSocket STOMP SUBSCRIBE rejected: unauthenticated session");
            throw new AccessDeniedException("Authentication required");
        }

        String destination = accessor.getDestination();
        if (destination == null) {
            log.warn("WebSocket STOMP SUBSCRIBE rejected for userId={}: null destination", principal.userId());
            throw new AccessDeniedException("Invalid subscription destination");
        }

        if (USER_NOTIFICATIONS_TOPIC.equals(destination)) {
            return;
        }

        Matcher matcher = WORKSPACE_EVENTS_TOPIC.matcher(destination);
        if (!matcher.matches()) {
            log.warn("WebSocket STOMP SUBSCRIBE rejected for userId={}: disallowed destination", principal.userId());
            throw new AccessDeniedException("Subscription destination is not permitted");
        }

        UUID workspaceId;
        try {
            workspaceId = UUID.fromString(matcher.group(1));
        } catch (IllegalArgumentException ex) {
            log.warn("WebSocket STOMP SUBSCRIBE rejected for userId={}: invalid workspace ID", principal.userId());
            throw new AccessDeniedException("Invalid workspace identifier");
        }

        try {
            authorizationService.requireMembership(workspaceId, principal.userId());
        } catch (RuntimeException ex) {
            log.warn("WebSocket STOMP SUBSCRIBE rejected: userId={} is not a member of workspaceId={}",
                    principal.userId(), workspaceId);
            throw new AccessDeniedException("Workspace subscription denied");
        }
    }

    private void handleSend(StompHeaderAccessor accessor) {
        log.warn("WebSocket STOMP SEND rejected for destination={}", accessor.getDestination());
        throw new AccessDeniedException("Client-to-broker messaging is not permitted");
    }

    private void handleDisconnect(StompHeaderAccessor accessor) {
        String sessionId = accessor.getSessionId();
        if (sessionId != null) {
            activeSessions.remove(sessionId);
            log.debug("WebSocket STOMP DISCONNECT sessionId={}, activeSessions={}", sessionId, activeSessions.size());
        }
    }

    public int getActiveSessionCount() {
        return activeSessions.size();
    }
}
