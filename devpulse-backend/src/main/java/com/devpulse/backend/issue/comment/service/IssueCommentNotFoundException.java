package com.devpulse.backend.issue.comment.service;

/**
 * Thrown when a comment does not exist or does not belong to the requested issue.
 */
public class IssueCommentNotFoundException extends RuntimeException {

    public IssueCommentNotFoundException(String message) {
        super(message);
    }
}
