package com.devpulse.backend.notification.config;

import com.devpulse.backend.outbox.config.OutboxProperties;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the dedicated durable notifications queue bound to {@code devpulse.domain.events}
 * and configures its bounded-retry, dead-letter-capable listener container factory.
 */
@Configuration
@EnableConfigurationProperties(NotificationProperties.class)
public class RabbitMqNotificationConfig {

    @Bean
    public Queue notificationsQueue(
            NotificationProperties notificationProperties,
            OutboxProperties outboxProperties
    ) {
        return QueueBuilder.durable(notificationProperties.getQueue())
                .withArgument("x-dead-letter-exchange", outboxProperties.getDeadLetterExchange())
                .withArgument("x-dead-letter-routing-key", outboxProperties.getDeadLetterRoutingKey())
                .build();
    }

    @Bean
    public Binding notificationsBinding(
            Queue notificationsQueue,
            TopicExchange domainEventsExchange,
            NotificationProperties notificationProperties
    ) {
        return BindingBuilder.bind(notificationsQueue)
                .to(domainEventsExchange)
                .with(notificationProperties.getRoutingKeyPattern());
    }

    @Bean
    public SimpleRabbitListenerContainerFactory notificationListenerContainerFactory(
            ConnectionFactory connectionFactory,
            MessageConverter outboxMessageConverter,
            NotificationProperties notificationProperties
    ) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(outboxMessageConverter);
        factory.setDefaultRequeueRejected(false);
        factory.setConcurrentConsumers(notificationProperties.getConcurrency());
        factory.setMaxConcurrentConsumers(notificationProperties.getMaxConcurrency());
        factory.setAdviceChain(
                RetryInterceptorBuilder.stateless()
                        .maxRetries(notificationProperties.getMaxRetries())
                        .backOffOptions(200L, 2.0, 1000L)
                        .recoverer(new RejectAndDontRequeueRecoverer())
                        .build()
        );
        return factory;
    }
}
