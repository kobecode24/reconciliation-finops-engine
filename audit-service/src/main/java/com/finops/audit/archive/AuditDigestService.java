package com.finops.audit.archive;

import com.finops.common.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Stores the newest hash of every tenant outside the database once a day. Someone with full
 * access to the database could recalculate the whole chain after a change; they cannot also
 * change yesterday's digest.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditDigestService {

    private static final int MAX_AGE_DAYS = 7;

    private final JdbcClient jdbc;
    private final ObjectStore store;
    private final JsonMapper jsonMapper;

    @Scheduled(cron = "${audit.digest.cron}", zone = "UTC")
    public void storeDigest() {
        List<ChainHead> heads = jdbc.sql("SELECT * FROM audit_chain_heads()").query(ChainHead.class).list();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        store.put(key(today), RequestBody.fromBytes(jsonMapper.writeValueAsBytes(heads)));
        log.info("Stored audit digest for {} tenants", heads.size());
    }

    /** Looks up the newest digest of the last days and compares it with the current tenant's log. */
    public DigestCheck compareWithLastDigest() {
        String tenant = TenantContext.require();
        for (int age = 0; age <= MAX_AGE_DAYS; age++) {
            LocalDate date = LocalDate.now(ZoneOffset.UTC).minusDays(age);
            Optional<String> digest = store.read(key(date));
            if (digest.isPresent()) {
                return Arrays.stream(jsonMapper.readValue(digest.get(), ChainHead[].class))
                        .filter(head -> head.tenantId().equals(tenant))
                        .findFirst()
                        .map(head -> new DigestCheck(isUnchanged(head) ? Status.MATCH : Status.MISMATCH, date))
                        .orElse(new DigestCheck(Status.NONE, null)); // tenant is newer than the digest
            }
        }
        return new DigestCheck(Status.NONE, null);
    }

    private boolean isUnchanged(ChainHead head) {
        return jdbc.sql("SELECT row_hash FROM audit_log WHERE tenant_id = :tenant AND chain_seq = :seq")
                .param("tenant", head.tenantId())
                .param("seq", head.chainSeq())
                .query(String.class)
                .optional()
                .filter(head.rowHash()::equals)
                .isPresent();
    }

    private static String key(LocalDate date) {
        return "digests/" + date + ".json";
    }

    public enum Status { MATCH, MISMATCH, NONE }

    public record DigestCheck(Status status, LocalDate date) {
    }

    record ChainHead(String tenantId, long chainSeq, String rowHash) {
    }
}
