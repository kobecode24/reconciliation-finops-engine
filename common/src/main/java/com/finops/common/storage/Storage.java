package com.finops.common.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3BaseClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;

/**
 * Where the files are: MinIO, with an address and keys, or S3. For S3 both stay empty. Then the
 * rights come from the service account of the pod, and there is no key that somebody could steal.
 *
 * @param publicEndpoint the storage as the browser sees it. It is part of the signature of a link,
 *                       so it cannot be replaced later
 * @param region         MinIO ignores it, but the SDK wants one
 */
@ConfigurationProperties("minio")
public record Storage(String endpoint, String publicEndpoint, String accessKey, String secretKey, String region) {

    public <B extends S3BaseClientBuilder<B, ?>> B connect(B client) {
        if (!endpoint.isBlank()) {
            client.endpointOverride(URI.create(endpoint)).forcePathStyle(true);
        }
        return client.region(Region.of(region)).credentialsProvider(credentials());
    }

    /** Signs links with which a browser may upload or download one file. It makes no call to the storage. */
    public S3Presigner presigner() {
        S3Presigner.Builder presigner = S3Presigner.builder()
                .region(Region.of(region)).credentialsProvider(credentials());
        if (!publicEndpoint.isBlank()) {
            presigner.endpointOverride(URI.create(publicEndpoint))
                    .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build());
        }
        return presigner.build();
    }

    private AwsCredentialsProvider credentials() {
        return accessKey.isBlank()
                ? DefaultCredentialsProvider.builder().build()
                : StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
    }
}
