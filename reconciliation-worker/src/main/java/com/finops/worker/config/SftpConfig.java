package com.finops.worker.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * SFTP connection configuration for bank statement ingestion.
 *
 * <p>Supports SSH key-pair authentication (no passwords).
 * Configured via environment variables with sensible defaults.
 *
 * <p><strong>File routing after processing:</strong>
 * <ul>
 *   <li>Success → {@code archiveDirectory}</li>
 *   <li>Parse failure / corrupt → {@code quarantineDirectory}</li>
 *   <li>SHA-256 duplicate → skip (don't download, log only)</li>
 * </ul>
 */
@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "sftp")
public class SftpConfig {

    /** SFTP server hostname */
    private String host = "sftp.bank.com";

    /** SFTP port (default 22) */
    private int port = 22;

    /** SFTP username for authentication */
    private String username = "finops";

    /** Path to SSH private key file (PEM format) */
    private String privateKeyPath = "/etc/finops/id_rsa";

    /** Remote directory to poll for new bank statement files */
    private String remoteDirectory = "/incoming/statements";

    /** Archive directory for successfully processed files */
    private String archiveDirectory = "/archive/processed";

    /** Quarantine directory for failed/corrupt files */
    private String quarantineDirectory = "/error/quarantine";

    /** Polling interval in seconds (default: 15 minutes = 900 seconds) */
    private int pollIntervalSeconds = 900;

    /** Whether SFTP ingestion is enabled */
    private boolean enabled = false;
}
