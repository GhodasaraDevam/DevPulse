package com.devpulse.backend.outbox.entity;

/**
 * Processing lifecycle status for transactional outbox events.
 */
public enum OutboxStatus {
    PENDING,
    PROCESSING,
    PUBLISHED,
    FAILED
}
