package com.devpulse.backend.github.exception;

/**
 * Thrown when a GitHub App installation conflicts with another workspace or is suspended/inactive.
 */
public class GitHubAppInstallationConflictException extends RuntimeException {

    public GitHubAppInstallationConflictException(String message) {
        super(message);
    }
}
