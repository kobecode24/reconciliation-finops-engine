package com.finops.gateway.config;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;

/**
 * AWS SDK v2 S3AsyncClient — configured to target MinIO (S3-compatible).
 * Uses Netty HTTP client for fully non-blocking I/O.
 * Auto-creates the batch bucket on startup if it doesn't exist.
 */
@Slf4j
@Configuration
public class S3Config {

    @Value("${minio.endpoint}")
    private String endpoint;

    @Value("${minio.access-key}")
    private String accessKey;

    @Value("${minio.secret-key}")
    private String secretKey;

    @Value("${minio.bucket}")
    private String bucket;

    @Bean
    public S3AsyncClient s3AsyncClient() {
        return S3AsyncClient.builder()
                .endpointOverride(URI.create(endpoint))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)))
                .region(Region.US_EAST_1) // MinIO ignores region, but SDK requires it
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true) // Required for MinIO
                        .build())
                .build();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initBucket(ApplicationReadyEvent event) {
        S3AsyncClient client = event.getApplicationContext().getBean(S3AsyncClient.class);
        client.headBucket(HeadBucketRequest.builder().bucket(bucket).build())
                .whenComplete((resp, err) -> {
                    if (err != null) {
                        // Bucket doesn't exist — create it
                        client.createBucket(CreateBucketRequest.builder().bucket(bucket).build())
                                .whenComplete((createResp, createErr) -> {
                                    if (createErr != null) {
                                        log.warn("Could not create MinIO bucket '{}': {}. Will retry on first upload.",
                                                bucket, createErr.getMessage());
                                    } else {
                                        log.info("Created MinIO bucket: {}", bucket);
                                    }
                                });
                    } else {
                        log.info("MinIO bucket already exists: {}", bucket);
                    }
                });
    }

    /**
     * S3Presigner — generates pre-signed PUT URLs for direct client-to-MinIO uploads.
     * The presigner does NOT make network calls; it only signs URLs using HMAC-SHA256.
     * Uses the same credentials and endpoint as the S3AsyncClient.
     */
    @Bean
    public S3Presigner s3Presigner() {
        return S3Presigner.builder()
                .endpointOverride(URI.create(endpoint))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)))
                .region(Region.US_EAST_1)
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true)
                        .build())
                .build();
    }
}
