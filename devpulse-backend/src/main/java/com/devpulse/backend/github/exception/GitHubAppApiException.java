package com.devpulse.backend.github.exception;

/**
 * Typed exception for outbound GitHub App REST API failures.
 * Never includes credentials, JWTs, installation tokens, or Authorization headers.
 */
public class GitHubAppApiException extends RuntimeException {

    public enum ErrorType {
        UNAUTHORIZED,
        FORBIDDEN,
        NOT_FOUND,
        VALIDATION_ERROR,
        RATE_LIMITED,
        UPSTREAM_ERROR,
        NETWORK_OR_TIMEOUT,
        MALFORMED_RESPONSE
    }

    private final ErrorType errorType;
    private final int httpStatus;
    private final Long retryAfterSeconds;

    public GitHubAppApiException(ErrorType errorType, int httpStatus, String message) {
        this(errorType, httpStatus, null, message, null);
    }

    public GitHubAppApiException(
            ErrorType errorType,
            int httpStatus,
            Long retryAfterSeconds,
            String message
    ) {
        this(errorType, httpStatus, retryAfterSeconds, message, null);
    }

    public GitHubAppApiException(
            ErrorType errorType,
            int httpStatus,
            Long retryAfterSeconds,
            String message,
            Throwable cause
    ) {
        super(message, cause);
        this.errorType = errorType;
        this.httpStatus = httpStatus;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public ErrorType getErrorType() {
        return errorType;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
