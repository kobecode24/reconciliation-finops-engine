package com.finops.gateway.config;

import com.finops.common.storage.Storage;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.event.EventListener;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.services.s3.S3AsyncClient;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** The file storage, without blocking a thread. Creates the bucket at the start if it is missing. */
@Slf4j
@Configuration
@EnableConfigurationProperties(Storage.class)
public class S3Config {

    @Value("${minio.bucket}")
    private String bucket;

    @Bean
    public S3AsyncClient s3AsyncClient(Storage storage) {
        return storage.connect(S3AsyncClient.builder()).build();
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

    /** Signs the links with which the browser uploads a file directly to the storage. */
    @Bean
    public S3Presigner s3Presigner(Storage storage) {
        return storage.presigner();
    }
}
