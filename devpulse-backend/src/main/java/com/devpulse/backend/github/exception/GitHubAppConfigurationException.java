package com.devpulse.backend.github.exception;

/**
 * Thrown when GitHub App configuration or private key material is missing or invalid.
 * Never includes secret key contents or tokens in its message.
 */
public class GitHubAppConfigurationException extends RuntimeException {

    public GitHubAppConfigurationException(String message) {
        super(message);
    }

    public GitHubAppConfigurationException(String message, Throwable cause) {
        super(message, cause);
    }
}
