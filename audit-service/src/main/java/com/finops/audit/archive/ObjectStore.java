package com.finops.audit.archive;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectLockMode;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** A bucket with Object Lock: what is written there cannot be overwritten or deleted early. */
@Slf4j
@Component
public class ObjectStore {

    private final S3Client s3;
    private final String bucket;
    private final Duration retention;

    public ObjectStore(@Value("${minio.endpoint}") String endpoint,
                       @Value("${minio.access-key}") String accessKey,
                       @Value("${minio.secret-key}") String secretKey,
                       @Value("${audit.storage.bucket}") String bucket,
                       @Value("${audit.storage.retention}") Duration retention) {
        this.bucket = bucket;
        this.retention = retention;
        this.s3 = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.US_EAST_1) // required by the SDK, ignored by MinIO
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)))
                .build();
    }

    public void put(String key, RequestBody content) {
        try {
            s3.headBucket(request -> request.bucket(bucket));
        } catch (NoSuchBucketException e) {
            log.info("Creating bucket {} with Object Lock", bucket);
            s3.createBucket(request -> request.bucket(bucket).objectLockEnabledForBucket(true));
        }
        s3.putObject(request -> request.bucket(bucket).key(key)
                .objectLockMode(ObjectLockMode.GOVERNANCE)
                .objectLockRetainUntilDate(Instant.now().plus(retention)), content);
    }

    public void put(String key, Path file) {
        put(key, RequestBody.fromFile(file));
    }

    public Optional<String> read(String key) {
        try {
            return Optional.of(s3.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asUtf8String());
        } catch (NoSuchKeyException | NoSuchBucketException e) {
            return Optional.empty();
        }
    }
}
