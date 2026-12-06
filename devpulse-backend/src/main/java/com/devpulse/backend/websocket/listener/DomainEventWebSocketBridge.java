package com.devpulse.backend.websocket.listener;

import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import com.devpulse.backend.websocket.dto.WorkspaceWebSocketEvent;
import com.devpulse.backend.websocket.service.WorkspaceRoutingResolver;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Bridges verified domain events from RabbitMQ ({@code devpulse.domain.events.queue})
 * to workspace-scoped STOMP topics ({@code /topic/workspaces/{workspaceId}/events}).
 */
@Component
public class DomainEventWebSocketBridge {

    private static final Logger log = LoggerFactory.getLogger(DomainEventWebSocketBridge.class);

    private final WorkspaceRoutingResolver routingResolver;
    private final SimpMessagingTemplate messagingTemplate;

    public DomainEventWebSocketBridge(
            WorkspaceRoutingResolver routingResolver,
            SimpMessagingTemplate messagingTemplate
    ) {
        this.routingResolver = routingResolver;
        this.messagingTemplate = messagingTemplate;
    }

    @RabbitListener(
            queues = "${app.outbox.queue:devpulse.domain.events.queue}",
            containerFactory = "domainEventListenerContainerFactory",
            autoStartup = "${app.websocket.bridge-enabled:true}"
    )
    public void onDomainEvent(DomainEventEnvelope envelope) {
        try {
            UUID workspaceId = routingResolver.resolveWorkspaceId(envelope);
            WorkspaceWebSocketEvent wsEvent = new WorkspaceWebSocketEvent(
                    envelope.eventId(),
                    envelope.eventType(),
                    envelope.eventVersion(),
                    envelope.aggregateType(),
                    envelope.aggregateId(),
                    workspaceId,
                    envelope.occurredAt(),
                    WorkspaceWebSocketEvent.sanitizePayload(envelope.payload())
            );

            String destination = "/topic/workspaces/" + workspaceId + "/events";
            messagingTemplate.convertAndSend(destination, wsEvent);
            log.debug("Broadcasted eventId={} eventType={} to workspaceId={}",
                    envelope.eventId(), envelope.eventType(), workspaceId);
        } catch (RuntimeException ex) {
            log.warn("Failed to bridge domain eventId={} eventType={}: {}",
                    envelope != null ? envelope.eventId() : null,
                    envelope != null ? envelope.eventType() : null,
                    ex.getMessage());
            throw ex;
        }
    }
}
