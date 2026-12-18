package com.devpulse.backend.issue.attachment.service;

import java.io.InputStream;
import java.time.Instant;
import java.util.List;

/**
 * Storage abstraction decoupling issue attachment business logic from the underlying object store.
 */
public interface AttachmentStorageService {

    record StoredObjectSummary(String key, long sizeBytes, Instant lastModified) {
    }

    record StoredObjectPage(List<StoredObjectSummary> objects, boolean truncated, String nextContinuationToken) {
    }

    void store(String storageKey, InputStream content, long contentLength, String contentType);

    InputStream download(String storageKey);

    void delete(String storageKey);

    boolean exists(String storageKey);

    StoredObjectPage listObjects(String continuationToken, int maxKeys);
}
