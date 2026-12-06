package com.devpulse.backend.issue.comment.service;

/**
 * Thrown when a user attempts to edit or delete a comment authored by someone else.
 */
public class CommentOwnershipException extends RuntimeException {

    public CommentOwnershipException(String message) {
        super(message);
    }
}
