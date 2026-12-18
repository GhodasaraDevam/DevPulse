package com.devpulse.backend.github.exception;

/**
 * Thrown when GitHub App endpoints are called while GitHub App integration is disabled.
 */
public class GitHubAppDisabledException extends RuntimeException {

    public GitHubAppDisabledException(String message) {
        super(message);
    }
}
