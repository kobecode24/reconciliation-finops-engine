package com.finops.audit.archive;

import lombok.extern.slf4j.Slf4j;
import com.finops.common.storage.Storage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectLockMode;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** A bucket with Object Lock: what is written there cannot be overwritten or deleted early. */
@Slf4j
@Component
@EnableConfigurationProperties(Storage.class)
public class ObjectStore {

    private final S3Client s3;
    private final String bucket;
    private final Duration retention;
    private final ObjectLockMode lockMode;

    /** @param lockMode with COMPLIANCE not even an administrator can delete something early, with GOVERNANCE one can */
    public ObjectStore(Storage storage, @Value("${audit.storage.bucket}") String bucket,
                       @Value("${audit.storage.retention}") Duration retention,
                       @Value("${audit.storage.lock-mode}") ObjectLockMode lockMode) {
        this.bucket = bucket;
        this.retention = retention;
        this.lockMode = lockMode;
        this.s3 = storage.connect(S3Client.builder()).build();
    }

    public void put(String key, RequestBody content) {
        try {
            s3.headBucket(request -> request.bucket(bucket));
        } catch (NoSuchBucketException e) {
            log.info("Creating bucket {} with Object Lock", bucket);
            s3.createBucket(request -> request.bucket(bucket).objectLockEnabledForBucket(true));
        }
        s3.putObject(request -> request.bucket(bucket).key(key)
                .objectLockMode(lockMode)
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
