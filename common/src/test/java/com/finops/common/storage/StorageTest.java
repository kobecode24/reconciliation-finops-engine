package com.finops.common.storage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URL;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class StorageTest {

    @Test
    @DisplayName("upload links of MinIO contain the address that the browser can reach")
    void minio() {
        Storage storage = new Storage("http://minio:9000", "https://files.example.org:8443", "key", "secret", "us-east-1");

        assertThat(uploadLink(storage)).hasProtocol("https").hasHost("files.example.org").hasPort(8443).hasPath("/files/a.csv")
                .hasParameter("X-Amz-Signature");
        try (S3Client client = storage.connect(S3Client.builder()).build()) {
            assertThat(client.serviceClientConfiguration().endpointOverride()).hasValueSatisfying(
                    address -> assertThat(address).hasHost("minio"));
        }
    }

    @Test
    @DisplayName("without an address it is S3 in the region of the cluster, with the rights of the pod")
    void s3() {
        System.setProperty("aws.accessKeyId", "from-the-pod");
        System.setProperty("aws.secretAccessKey", "secret");
        try {
            Storage storage = new Storage("", "", "", "", "eu-central-1");

            assertThat(uploadLink(storage)).hasProtocol("https").hasHost("files.s3.eu-central-1.amazonaws.com").hasPath("/a.csv");
            assertThat(uploadLink(storage).getQuery()).contains("X-Amz-Credential=from-the-pod");
            try (S3Client client = storage.connect(S3Client.builder()).build()) {
                assertThat(client.serviceClientConfiguration().endpointOverride()).isEmpty();
            }
        } finally {
            System.clearProperty("aws.accessKeyId");
            System.clearProperty("aws.secretAccessKey");
        }
    }

    private static URL uploadLink(Storage storage) {
        try (S3Presigner presigner = storage.presigner()) {
            return presigner.presignPutObject(link -> link.signatureDuration(Duration.ofMinutes(1))
                    .putObjectRequest(file -> file.bucket("files").key("a.csv"))).url();
        }
    }
}
