package com.devpulse.backend.issue.attachment.config;

import java.net.URI;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

/**
 * Configures the S3-compatible MinIO client and fails fast if required storage settings are missing.
 */
@Configuration
@EnableConfigurationProperties({AttachmentProperties.class, StorageCleanupProperties.class})
public class AttachmentStorageConfig {

    @Bean
    public S3Client s3Client(AttachmentProperties properties) {
        if (isBlank(properties.getEndpoint())) {
            throw new IllegalStateException("app.storage.endpoint (MINIO_ENDPOINT) must be configured");
        }
        if (isBlank(properties.getAccessKey())) {
            throw new IllegalStateException("app.storage.access-key (MINIO_ACCESS_KEY) must be configured");
        }
        if (isBlank(properties.getSecretKey())) {
            throw new IllegalStateException("app.storage.secret-key (MINIO_SECRET_KEY) must be configured");
        }

        URI endpointUri = URI.create(properties.getEndpoint().trim());
        AwsBasicCredentials credentials = AwsBasicCredentials.create(
                properties.getAccessKey().trim(),
                properties.getSecretKey().trim()
        );

        return S3Client.builder()
                .endpointOverride(endpointUri)
                .region(Region.of(properties.getRegion().trim()))
                .credentialsProvider(StaticCredentialsProvider.create(credentials))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true)
                        .build())
                .build();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
