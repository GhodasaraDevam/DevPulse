package com.devpulse.backend.github.exception;

/**
 * Thrown when a GitHub App installation callback state token is invalid, expired, reused, or mismatched.
 */
public class GitHubAppStateException extends RuntimeException {

    public GitHubAppStateException(String message) {
        super(message);
    }
}
