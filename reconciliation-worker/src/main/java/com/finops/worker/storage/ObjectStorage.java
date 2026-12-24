package com.finops.worker.storage;

import com.finops.common.storage.Storage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;

import java.io.InputStream;

/** The bucket with the uploaded files and the signed reports (MinIO or S3). */
@Component
@EnableConfigurationProperties(Storage.class)
public class ObjectStorage {

    private final S3Client s3;
    private final String bucket;

    public ObjectStorage(Storage storage, @Value("${minio.bucket}") String bucket) {
        this.bucket = bucket;
        this.s3 = storage.connect(S3Client.builder()).build();
    }

    public InputStream open(String key) {
        return s3.getObject(request -> request.bucket(bucket).key(key));
    }

    public void put(String key, byte[] content) {
        s3.putObject(request -> request.bucket(bucket).key(key), RequestBody.fromBytes(content));
    }
}
