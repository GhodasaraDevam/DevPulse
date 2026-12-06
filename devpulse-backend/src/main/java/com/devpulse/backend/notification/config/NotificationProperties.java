package com.devpulse.backend.notification.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Externalized configuration properties for the notification RabbitMQ queue and consumer.
 */
@Validated
@ConfigurationProperties(prefix = "app.notification")
public class NotificationProperties {

    @NotBlank
    private String queue = "devpulse.notifications.queue";

    @NotBlank
    private String routingKeyPattern = "devpulse.#";

    @Min(1)
    private int concurrency = 1;

    @Min(1)
    private int maxConcurrency = 4;

    @Min(1)
    private int maxRetries = 3;

    public String getQueue() {
        return queue;
    }

    public void setQueue(String queue) {
        this.queue = queue;
    }

    public String getRoutingKeyPattern() {
        return routingKeyPattern;
    }

    public void setRoutingKeyPattern(String routingKeyPattern) {
        this.routingKeyPattern = routingKeyPattern;
    }

    public int getConcurrency() {
        return concurrency;
    }

    public void setConcurrency(int concurrency) {
        this.concurrency = concurrency;
    }

    public int getMaxConcurrency() {
        return maxConcurrency;
    }

    public void setMaxConcurrency(int maxConcurrency) {
        this.maxConcurrency = maxConcurrency;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }
}
