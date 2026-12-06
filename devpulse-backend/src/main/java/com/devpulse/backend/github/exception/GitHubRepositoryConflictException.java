package com.devpulse.backend.github.exception;

/**
 * Thrown when a project already has a connected repository or the GitHub repository is linked elsewhere.
 */
public class GitHubRepositoryConflictException extends RuntimeException {

    public GitHubRepositoryConflictException(String message) {
        super(message);
    }
}
