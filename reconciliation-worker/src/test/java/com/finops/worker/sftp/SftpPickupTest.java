package com.finops.worker.sftp;

import com.finops.worker.domain.entity.ReconciliationBatch;
import com.finops.worker.matching.Side;
import com.finops.worker.service.BatchRegistration;
import com.finops.worker.storage.ObjectStorage;
import com.finops.worker.workflow.WorkflowStarter;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter;
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.KeyPair;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Against a real SFTP server that runs inside the test. */
class SftpPickupTest {

    private static final UUID ACCOUNT = UUID.randomUUID();

    @TempDir Path temp;
    private final ObjectStorage storage = mock(ObjectStorage.class);
    private final BatchRegistration registration = mock(BatchRegistration.class);
    private final WorkflowStarter workflows = mock(WorkflowStarter.class);
    private final SshServer server = SshServer.setUpDefaultServer();
    private Path inbox;
    private Path knownHosts;
    private SftpPickup pickup;

    @BeforeEach
    void startServer() throws Exception {
        KeyPair hostKey = KeyUtils.generateKeyPair("ecdsa-sha2-nistp256", 256);
        KeyPair userKey = KeyUtils.generateKeyPair("ecdsa-sha2-nistp256", 256);
        inbox = Files.createDirectories(temp.resolve("server/in"));
        server.setHost("localhost");
        server.setPort(0);
        server.setKeyPairProvider(KeyPairProvider.wrap(hostKey));
        server.setPublickeyAuthenticator((user, key, session) ->
                user.equals("finops") && KeyUtils.compareKeys(key, userKey.getPublic()));
        server.setSubsystemFactories(List.of(new SftpSubsystemFactory()));
        server.setFileSystemFactory(new VirtualFileSystemFactory(temp.resolve("server")));
        server.start();

        Path privateKey = temp.resolve("id");
        try (OutputStream out = Files.newOutputStream(privateKey)) {
            OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(userKey, "", null, out);
        }
        knownHosts = temp.resolve("known_hosts");
        trust(hostKey);
        pickup = new SftpPickup(new SftpProperties(true, "localhost", server.getPort(), "finops", privateKey, knownHosts,
                Duration.ofSeconds(30), List.of(new SftpProperties.Directory("/in", "acme", ACCOUNT, Side.BANK))),
                storage, registration, workflows);
    }

    private void trust(KeyPair key) throws IOException {
        Files.writeString(knownHosts, "[localhost]:%d %s%n".formatted(server.getPort(), PublicKeyEntry.toString(key.getPublic())));
    }

    @AfterEach
    void stopServer() throws IOException {
        server.stop(true);
    }

    @Test
    void fileIsTakenOnceAndMoved() throws Exception {
        drop("march.sta", Duration.ofMinutes(5));
        drop("still-writing.sta", Duration.ZERO);

        pickup.poll();
        pickup.poll();

        ArgumentCaptor<ReconciliationBatch> batch = ArgumentCaptor.captor();
        verify(registration).register(batch.capture());
        assertThat(batch.getValue().getFileName()).isEqualTo("march.sta");
        assertThat(batch.getValue().getAccountId()).isEqualTo(ACCOUNT);
        assertThat(batch.getValue().getSide()).isEqualTo(Side.BANK);
        verify(storage).put(eq(batch.getValue().getFilePath()), eq("content".getBytes()));
        verify(workflows).startImport(batch.getValue().getId());
        assertThat(inbox.resolve("processed/" + batch.getValue().getId() + "-march.sta")).exists();
        assertThat(inbox.resolve("march.sta")).doesNotExist();
        assertThat(inbox.resolve("still-writing.sta")).exists();
    }

    @Test
    void afterAnErrorTheFileIsTakenAgainWithTheSameId() throws Exception {
        drop("march.sta", Duration.ofMinutes(5));
        doThrow(new IllegalStateException("Temporal is down")).doNothing().when(workflows).startImport(any());

        pickup.poll();
        assertThat(inbox.resolve("march.sta")).exists();
        pickup.poll();

        ArgumentCaptor<UUID> ids = ArgumentCaptor.captor();
        verify(workflows, org.mockito.Mockito.times(2)).startImport(ids.capture());
        assertThat(ids.getAllValues().get(0)).isEqualTo(ids.getAllValues().get(1));
        assertThat(inbox.resolve("march.sta")).doesNotExist();
    }

    @Test
    void unknownServerIsRefused() throws Exception {
        drop("march.sta", Duration.ofMinutes(5));
        trust(KeyUtils.generateKeyPair("ecdsa-sha2-nistp256", 256));
        assertThatThrownBy(pickup::poll).isInstanceOf(IOException.class);
        verify(registration, never()).register(any());
    }

    private void drop(String name, Duration age) throws IOException {
        Path file = Files.writeString(inbox.resolve(name), "content");
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minus(age)));
    }
}
