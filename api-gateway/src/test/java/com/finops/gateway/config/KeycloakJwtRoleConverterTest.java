package com.finops.gateway.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link KeycloakJwtRoleConverter} — Tier 1 Critical Security.
 *
 * <p><strong>Why this matters:</strong> If the converter fails to extract roles from
 * Keycloak's nested {@code realm_access.roles} claim, ALL endpoint RBAC enforcement
 * silently degrades to "deny-all" or "permit-all" depending on the security chain
 * fallback, creating catastrophic privilege escalation or lockout.
 *
 * <p><strong>Keycloak JWT structure:</strong>
 * <pre>
 * {
 *   "realm_access": {
 *     "roles": ["finops-analyst", "finops-admin"]
 *   }
 * }
 * </pre>
 *
 * <p>The converter must:
 * <ol>
 *   <li>Extract roles from the nested {@code realm_access.roles} claim</li>
 *   <li>Uppercase and replace hyphens with underscores</li>
 *   <li>Prefix with {@code ROLE_}</li>
 *   <li>Return empty collection for missing/null claims (no NPE)</li>
 * </ol>
 *
 * @see KeycloakJwtRoleConverter
 */
@DisplayName("KeycloakJwtRoleConverter — JWT Claim → Spring Security Authorities")
class KeycloakJwtRoleConverterTest {

    private KeycloakJwtRoleConverter converter;

    @BeforeEach
    void setUp() {
        converter = new KeycloakJwtRoleConverter();
    }

    // ═══════════════════════════════════════════════════════════════════
    // Happy Path — Role Extraction
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Single realm role: 'finops-analyst' → ROLE_FINOPS_ANALYST")
    void singleRealmRole() {
        Jwt jwt = buildJwtWithRealmRoles(List.of("finops-analyst"));

        Collection<GrantedAuthority> authorities = converter.convert(jwt);

        assertThat(authorities)
                .hasSize(1)
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_FINOPS_ANALYST");
    }

    @Test
    @DisplayName("Multiple realm roles: analyst + admin → 2 authorities")
    void multipleRealmRoles() {
        Jwt jwt = buildJwtWithRealmRoles(List.of("finops-analyst", "finops-admin"));

        Collection<GrantedAuthority> authorities = converter.convert(jwt);

        assertThat(authorities)
                .hasSize(2)
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_FINOPS_ANALYST", "ROLE_FINOPS_ADMIN");
    }

    @Test
    @DisplayName("Role with multiple hyphens: 'finops-super-admin' → ROLE_FINOPS_SUPER_ADMIN")
    void roleWithMultipleHyphens() {
        Jwt jwt = buildJwtWithRealmRoles(List.of("finops-super-admin"));

        Collection<GrantedAuthority> authorities = converter.convert(jwt);

        assertThat(authorities)
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_FINOPS_SUPER_ADMIN");
    }

    @Test
    @DisplayName("Role already uppercase: 'FINOPS_AUDITOR' → ROLE_FINOPS_AUDITOR (no double-transform)")
    void alreadyUppercaseRole() {
        Jwt jwt = buildJwtWithRealmRoles(List.of("FINOPS_AUDITOR"));

        Collection<GrantedAuthority> authorities = converter.convert(jwt);

        assertThat(authorities)
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_FINOPS_AUDITOR");
    }

    // ═══════════════════════════════════════════════════════════════════
    // Edge Cases — Null/Missing Claims
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Null realm_access claim → empty authorities (no NPE)")
    void nullRealmAccess() {
        // JWT with no realm_access claim at all
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("user-123")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();

        Collection<GrantedAuthority> authorities = converter.convert(jwt);

        assertThat(authorities).isEmpty();
    }

    @Test
    @DisplayName("realm_access without 'roles' key → empty authorities (no NPE)")
    void realmAccessWithoutRolesKey() {
        // realm_access exists but has no "roles" entry
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("user-123")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("realm_access", Map.of("other_key", "other_value"))
                .build();

        Collection<GrantedAuthority> authorities = converter.convert(jwt);

        assertThat(authorities).isEmpty();
    }

    @Test
    @DisplayName("Empty roles list → empty authorities")
    void emptyRolesList() {
        Jwt jwt = buildJwtWithRealmRoles(List.of());

        Collection<GrantedAuthority> authorities = converter.convert(jwt);

        assertThat(authorities).isEmpty();
    }

    // ═══════════════════════════════════════════════════════════════════
    // Security-Critical Assertions
    // ═══════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("RBAC Matrix: Authorities compatible with SecurityConfig path matchers")
    void rbacMatrixAlignment() {
        // SecurityConfig expects: hasAnyRole("FINOPS_ANALYST", "FINOPS_ADMIN", "FINOPS_AUDITOR")
        // Spring's hasRole("X") checks for authority "ROLE_X"
        // Verify the converter produces exactly the authorities SecurityConfig expects
        Jwt jwt = buildJwtWithRealmRoles(
                List.of("finops-analyst", "finops-admin", "finops-auditor"));

        Collection<GrantedAuthority> authorities = converter.convert(jwt);

        assertThat(authorities)
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder(
                        "ROLE_FINOPS_ANALYST",  // POST /api/v1/batches
                        "ROLE_FINOPS_ADMIN",    // POST + GET /api/v1/batches
                        "ROLE_FINOPS_AUDITOR"   // GET /api/v1/batches
                );
    }

    // ═══════════════════════════════════════════════════════════════════
    // Helper
    // ═══════════════════════════════════════════════════════════════════

    /**
     * Build a synthetic JWT with Keycloak's realm_access.roles structure.
     */
    private Jwt buildJwtWithRealmRoles(List<String> roles) {
        return Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("user-123")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("realm_access", Map.of("roles", roles))
                .build();
    }
}
