package com.devpulse.backend.issue.attachment.service;

import java.io.InputStream;

/**
 * Storage abstraction decoupling issue attachment business logic from the underlying object store.
 */
public interface AttachmentStorageService {

    void store(String storageKey, InputStream content, long contentLength, String contentType);

    InputStream download(String storageKey);

    void delete(String storageKey);

    boolean exists(String storageKey);
}
