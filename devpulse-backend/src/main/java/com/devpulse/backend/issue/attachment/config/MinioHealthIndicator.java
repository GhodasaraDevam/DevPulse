package com.devpulse.backend.issue.attachment.config;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;

/**
 * Actuator health indicator verifying connectivity to the configured private MinIO bucket.
 */
@Component("minio")
public class MinioHealthIndicator implements HealthIndicator {

    private final S3Client s3Client;
    private final String bucket;

    public MinioHealthIndicator(S3Client s3Client, AttachmentProperties properties) {
        this.s3Client = s3Client;
        this.bucket = properties.getBucket().trim();
    }

    @Override
    public Health health() {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
            return Health.up()
                    .withDetail("bucket", bucket)
                    .build();
        } catch (Exception ex) {
            return Health.down()
                    .withDetail("bucket", bucket)
                    .withDetail("reason", "Object storage unreachable")
                    .build();
        }
    }
}
