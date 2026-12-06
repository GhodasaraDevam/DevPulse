package com.devpulse.backend.notification.listener;

import com.devpulse.backend.notification.service.NotificationService;
import com.devpulse.backend.outbox.dto.DomainEventEnvelope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Consumes domain events from {@code devpulse.notifications.queue} and delegates to
 * {@link NotificationService} for persistent and real-time user notifications.
 */
@Component
public class NotificationEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(NotificationEventConsumer.class);

    private final NotificationService notificationService;

    public NotificationEventConsumer(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @RabbitListener(
            queues = "${app.notification.queue:devpulse.notifications.queue}",
            containerFactory = "notificationListenerContainerFactory",
            autoStartup = "${app.notification.consumer-enabled:true}"
    )
    public void onDomainEvent(DomainEventEnvelope envelope) {
        try {
            notificationService.processDomainEvent(envelope);
        } catch (RuntimeException ex) {
            log.warn("Notification consumer failed for eventId={} eventType={}: {}",
                    envelope != null ? envelope.eventId() : null,
                    envelope != null ? envelope.eventType() : null,
                    ex.getMessage());
            throw ex;
        }
    }
}
