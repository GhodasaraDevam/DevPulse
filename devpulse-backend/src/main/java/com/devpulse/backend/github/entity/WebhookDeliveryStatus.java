package com.devpulse.backend.github.entity;

/**
 * Processing lifecycle status for persisted GitHub webhook deliveries.
 */
public enum WebhookDeliveryStatus {
    RECEIVED,
    PROCESSING,
    PROCESSED,
    FAILED
}
