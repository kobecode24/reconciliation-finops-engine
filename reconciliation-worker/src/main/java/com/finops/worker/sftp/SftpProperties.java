package com.finops.worker.sftp;

import com.finops.worker.matching.Side;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * Server from which bank files are picked up.
 *
 * @param knownHosts file with the server's public key, in the format of OpenSSH. A server with
 *                   another key is refused
 * @param settleTime files that changed more recently are left for the next time: the bank may still
 *                   be writing them
 */
@Validated
@ConfigurationProperties("sftp")
public record SftpProperties(
        boolean enabled,
        @DefaultValue("localhost") String host,
        @DefaultValue("22") int port,
        String username,
        Path privateKey,
        Path knownHosts,
        @DefaultValue("30s") Duration settleTime,
        @Valid @DefaultValue List<Directory> directories
) {
    /**
     * A directory and what its files are. Without an account a file holds both sides.
     */
    public record Directory(@NotBlank String path, @NotBlank String tenant, UUID accountId, Side side) {
        public Directory {
            if ((accountId == null) != (side == null)) {
                throw new IllegalArgumentException("sftp.directories: account-id and side belong together");
            }
        }
    }
}
