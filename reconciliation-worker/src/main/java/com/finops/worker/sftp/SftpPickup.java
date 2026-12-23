package com.finops.worker.sftp;

import com.finops.common.tenant.TenantContext;
import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.service.BatchRegistration;
import com.finops.worker.storage.ObjectStorage;
import com.finops.worker.workflow.WorkflowStarter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.keyverifier.KnownHostsServerKeyVerifier;
import org.apache.sshd.client.keyverifier.RejectAllServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.common.keyprovider.FileKeyPairProvider;
import org.apache.sshd.sftp.client.SftpClient;
import org.apache.sshd.sftp.client.SftpClientFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/**
 * Picks up files from an SFTP server and treats them like uploads. A file that was taken is moved
 * to the subdirectory {@code processed}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnBooleanProperty("sftp.enabled")
@EnableConfigurationProperties(SftpProperties.class)
public class SftpPickup {

    /** Stands in for the uploader, so that any person may decide about the matches. */
    public static final String USER = "sftp";

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final long MAX_SIZE = 50 * 1024 * 1024;

    private final SftpProperties properties;
    private final ObjectStorage storage;
    private final BatchRegistration registration;
    private final WorkflowStarter workflows;

    @Scheduled(fixedDelayString = "${sftp.interval}")
    public void poll() throws IOException {
        try (SshClient ssh = SshClient.setUpDefaultClient()) {
            ssh.setServerKeyVerifier(
                    new KnownHostsServerKeyVerifier(RejectAllServerKeyVerifier.INSTANCE, properties.knownHosts()));
            ssh.setKeyIdentityProvider(new FileKeyPairProvider(properties.privateKey()));
            ssh.start();
            try (ClientSession session = ssh.connect(properties.username(), properties.host(), properties.port())
                    .verify(TIMEOUT).getSession()) {
                session.auth().verify(TIMEOUT);
                try (SftpClient sftp = SftpClientFactory.instance().createSftpClient(session)) {
                    for (SftpProperties.Directory directory : properties.directories()) {
                        poll(sftp, directory);
                    }
                }
            }
        }
    }

    private void poll(SftpClient sftp, SftpProperties.Directory directory) throws IOException {
        Instant settled = Instant.now().minus(properties.settleTime());
        for (SftpClient.DirEntry entry : sftp.readDir(directory.path())) {
            SftpClient.Attributes attributes = entry.getAttributes();
            if (!attributes.isRegularFile() || entry.getFilename().startsWith(".")
                    || attributes.getModifyTime().toInstant().isAfter(settled)) {
                continue;
            }
            try {
                pickUp(sftp, directory, entry.getFilename(), attributes);
            } catch (RuntimeException | IOException e) {
                // One bad file must not keep the others waiting; it stays there and is tried again
                log.error("Could not pick up {}/{}", directory.path(), entry.getFilename(), e);
            }
        }
    }

    private void pickUp(SftpClient sftp, SftpProperties.Directory directory, String name,
                        SftpClient.Attributes attributes) throws IOException {
        if (attributes.getSize() > MAX_SIZE) {
            throw new IOException("The file is larger than 50 MB");
        }
        String path = directory.path() + "/" + name;
        // Derived from the file: if moving it fails, the next poll finds the same batch again
        UUID batchId = UUID.nameUUIDFromBytes((directory.tenant() + path + attributes.getSize()
                + attributes.getModifyTime()).getBytes(StandardCharsets.UTF_8));
        String key = "tenants/%s/sftp/%s/%s".formatted(directory.tenant(), batchId, name);
        byte[] content;
        try (InputStream file = sftp.read(path)) {
            content = file.readAllBytes();
        }
        storage.put(key, content);

        TenantContext.run(directory.tenant(), () -> {
            registration.register(ReconciliationBatch.builder()
                    .id(batchId).fileName(name).filePath(key).fileSizeBytes((long) content.length)
                    .fileType(extension(name)).uploadedBy(USER)
                    .accountId(directory.accountId()).side(directory.side()).autoReconcile(true)
                    .build());
            workflows.startImport(batchId);
        });

        String processed = directory.path() + "/processed";
        if (!exists(sftp, processed)) {
            sftp.mkdir(processed);
        }
        sftp.rename(path, processed + "/" + batchId + "-" + name);
        log.info("Picked up {} as batch {}", path, batchId);
    }

    private static boolean exists(SftpClient sftp, String path) {
        try {
            sftp.stat(path);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static String extension(String name) {
        String extension = name.substring(name.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
        return extension.substring(0, Math.min(10, extension.length())); // the import finds the real format
    }
}
