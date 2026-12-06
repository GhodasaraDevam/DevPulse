package com.devpulse.backend.outbox.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Declares durable RabbitMQ domain-event topology (topic exchange, queue, dead-letter exchange/queue)
 * and JSON message conversion for the transactional outbox publisher.
 */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(OutboxProperties.class)
public class RabbitMqOutboxConfig {

    @Bean
    public TopicExchange domainEventsExchange(OutboxProperties properties) {
        return ExchangeBuilder.topicExchange(properties.getExchange())
                .durable(true)
                .build();
    }

    @Bean
    public DirectExchange domainEventsDeadLetterExchange(OutboxProperties properties) {
        return ExchangeBuilder.directExchange(properties.getDeadLetterExchange())
                .durable(true)
                .build();
    }

    @Bean
    public Queue domainEventsDeadLetterQueue(OutboxProperties properties) {
        return QueueBuilder.durable(properties.getDeadLetterQueue()).build();
    }

    @Bean
    public Binding domainEventsDeadLetterBinding(
            Queue domainEventsDeadLetterQueue,
            DirectExchange domainEventsDeadLetterExchange,
            OutboxProperties properties
    ) {
        return BindingBuilder.bind(domainEventsDeadLetterQueue)
                .to(domainEventsDeadLetterExchange)
                .with(properties.getDeadLetterRoutingKey());
    }

    @Bean
    public Queue domainEventsQueue(OutboxProperties properties) {
        return QueueBuilder.durable(properties.getQueue())
                .withArgument("x-dead-letter-exchange", properties.getDeadLetterExchange())
                .withArgument("x-dead-letter-routing-key", properties.getDeadLetterRoutingKey())
                .build();
    }

    @Bean
    public Binding domainEventsBinding(
            Queue domainEventsQueue,
            TopicExchange domainEventsExchange,
            OutboxProperties properties
    ) {
        return BindingBuilder.bind(domainEventsQueue)
                .to(domainEventsExchange)
                .with(properties.getRoutingKeyPattern());
    }

    @Bean
    public MessageConverter outboxMessageConverter() {
        return new JacksonJsonMessageConverter("com.devpulse.backend.outbox.dto");
    }
}
