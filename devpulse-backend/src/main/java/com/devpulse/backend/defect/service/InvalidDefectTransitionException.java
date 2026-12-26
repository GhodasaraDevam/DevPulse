package com.devpulse.backend.defect.service;

/**
 * Thrown when a requested defect lifecycle transition is disallowed by the state-transition policy.
 */
public class InvalidDefectTransitionException extends RuntimeException {
    public InvalidDefectTransitionException(String message) {
        super(message);
    }
}
