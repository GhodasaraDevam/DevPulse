package com.devpulse.backend.github.exception;

/**
 * Thrown when a GitHub repository connection cannot be found for a project.
 */
public class GitHubRepositoryNotFoundException extends RuntimeException {

    public GitHubRepositoryNotFoundException(String message) {
        super(message);
    }
}
