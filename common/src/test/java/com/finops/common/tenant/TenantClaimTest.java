package com.finops.common.tenant;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TenantClaimTest {

    @Test
    void readsBothClaimShapes() {
        assertThat(TenantClaim.from(Map.of("organization", List.of("acme")))).contains("acme");
        assertThat(TenantClaim.from(Map.of("organization", Map.of("acme", Map.of("id", "1"))))).contains("acme");
    }

    @Test
    void rejectsMissingSeveralOrUnsafeTenants() {
        assertThat(TenantClaim.from(Map.of())).isEmpty();
        assertThat(TenantClaim.from(Map.of("organization", List.of("acme", "globex")))).isEmpty();
        assertThat(TenantClaim.from(Map.of("organization", List.of("../acme")))).isEmpty();
    }

    @Test
    void contextIsRestoredAfterNestingAndErrors() {
        TenantContext.run("acme", () -> {
            assertThatThrownBy(() -> TenantContext.run("globex", () -> {
                throw new IllegalStateException("boom");
            })).hasMessage("boom");
            assertThat(TenantContext.require()).isEqualTo("acme");
        });
        assertThat(TenantContext.get()).isNull();
    }
}
