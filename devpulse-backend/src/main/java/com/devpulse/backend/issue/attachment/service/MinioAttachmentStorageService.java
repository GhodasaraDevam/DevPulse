package com.devpulse.backend.issue.attachment.service;

import com.devpulse.backend.issue.attachment.config.AttachmentProperties;
import jakarta.annotation.PostConstruct;
import java.io.InputStream;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * MinIO-backed implementation of {@link AttachmentStorageService} using AWS SDK v2 S3 APIs.
 */
@Service
public class MinioAttachmentStorageService implements AttachmentStorageService {

    private static final Logger log = LoggerFactory.getLogger(MinioAttachmentStorageService.class);

    private final S3Client s3Client;
    private final String bucket;
    private final StorageCleanupMetrics metrics;

    public MinioAttachmentStorageService(S3Client s3Client, AttachmentProperties properties) {
        this(s3Client, properties, null);
    }

    @Autowired
    public MinioAttachmentStorageService(
            S3Client s3Client,
            AttachmentProperties properties,
            StorageCleanupMetrics metrics
    ) {
        this.s3Client = s3Client;
        this.bucket = properties.getBucket().trim();
        this.metrics = metrics;
    }

    @PostConstruct
    void ensureBucketExists() {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
        } catch (NoSuchBucketException ex) {
            createPrivateBucket();
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                createPrivateBucket();
            } else {
                log.error("Failed to verify object storage bucket '{}'", bucket, ex);
                throw new AttachmentStorageException("Unable to initialize attachment storage", ex);
            }
        } catch (SdkException ex) {
            log.error("Failed to connect to object storage for bucket '{}'", bucket, ex);
            throw new AttachmentStorageException("Unable to initialize attachment storage", ex);
        }
    }

    private void createPrivateBucket() {
        try {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
            log.info("Created private attachment bucket '{}'", bucket);
        } catch (S3Exception ex) {
            // Handle concurrent startup creation gracefully
            if (ex.statusCode() != 409) {
                log.error("Failed to create attachment bucket '{}'", bucket, ex);
                throw new AttachmentStorageException("Unable to initialize attachment storage", ex);
            }
        } catch (SdkException ex) {
            log.error("Failed to create attachment bucket '{}'", bucket, ex);
            throw new AttachmentStorageException("Unable to initialize attachment storage", ex);
        }
    }

    @Override
    public void store(String storageKey, InputStream content, long contentLength, String contentType) {
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(storageKey)
                    .contentType(contentType)
                    .contentLength(contentLength)
                    .build();
            s3Client.putObject(request, RequestBody.fromInputStream(content, contentLength));
        } catch (SdkException ex) {
            recordError("store");
            log.error("Failed to store object '{}' in bucket '{}'", storageKey, bucket, ex);
            throw new AttachmentStorageException("Failed to store attachment", ex);
        }
    }

    @Override
    public InputStream download(String storageKey) {
        try {
            GetObjectRequest request = GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(storageKey)
                    .build();
            return s3Client.getObject(request);
        } catch (NoSuchKeyException ex) {
            throw new IssueAttachmentNotFoundException("Attachment content not found");
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                throw new IssueAttachmentNotFoundException("Attachment content not found");
            }
            log.error("Failed to download object '{}' from bucket '{}'", storageKey, bucket, ex);
            throw new AttachmentStorageException("Failed to retrieve attachment", ex);
        } catch (SdkException ex) {
            recordError("download");
            log.error("Failed to download object '{}' from bucket '{}'", storageKey, bucket, ex);
            throw new AttachmentStorageException("Failed to retrieve attachment", ex);
        }
    }

    @Override
    public void delete(String storageKey) {
        try {
            DeleteObjectRequest request = DeleteObjectRequest.builder()
                    .bucket(bucket)
                    .key(storageKey)
                    .build();
            s3Client.deleteObject(request);
        } catch (SdkException ex) {
            recordError("delete");
            log.error("Failed to delete object '{}' from bucket '{}'", storageKey, bucket, ex);
            throw new AttachmentStorageException("Failed to delete attachment", ex);
        }
    }

    @Override
    public boolean exists(String storageKey) {
        try {
            HeadObjectRequest request = HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(storageKey)
                    .build();
            s3Client.headObject(request);
            return true;
        } catch (NoSuchKeyException ex) {
            return false;
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return false;
            }
            recordError("exists");
            log.error("Failed to check existence of object '{}' in bucket '{}'", storageKey, bucket, ex);
            throw new AttachmentStorageException("Failed to verify attachment", ex);
        } catch (SdkException ex) {
            recordError("exists");
            log.error("Failed to check existence of object '{}' in bucket '{}'", storageKey, bucket, ex);
            throw new AttachmentStorageException("Failed to verify attachment", ex);
        }
    }

    @Override
    public StoredObjectPage listObjects(String continuationToken, int maxKeys) {
        int boundedMaxKeys = Math.min(Math.max(maxKeys, 1), 200);
        try {
            ListObjectsV2Request.Builder builder = ListObjectsV2Request.builder()
                    .bucket(bucket)
                    .maxKeys(boundedMaxKeys);
            if (continuationToken != null && !continuationToken.isBlank()) {
                builder.continuationToken(continuationToken.trim());
            }
            ListObjectsV2Response response = s3Client.listObjectsV2(builder.build());
            List<StoredObjectSummary> items = response.contents().stream()
                    .map(obj -> new StoredObjectSummary(obj.key(), obj.size(), obj.lastModified()))
                    .toList();
            return new StoredObjectPage(items, Boolean.TRUE.equals(response.isTruncated()), response.nextContinuationToken());
        } catch (SdkException ex) {
            recordError("list");
            log.error("Failed to list objects in bucket '{}'", bucket, ex);
            throw new AttachmentStorageException("Failed to list attachment storage objects", ex);
        }
    }

    private void recordError(String operation) {
        if (metrics != null) {
            metrics.recordMinioError(operation);
        }
    }
}
