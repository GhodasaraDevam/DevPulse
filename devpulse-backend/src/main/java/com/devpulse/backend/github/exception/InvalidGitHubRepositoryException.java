package com.devpulse.backend.github.exception;

/**
 * Thrown when GitHub repository connection metadata violates domain validation invariants.
 */
public class InvalidGitHubRepositoryException extends RuntimeException {

    public InvalidGitHubRepositoryException(String message) {
        super(message);
    }
}
