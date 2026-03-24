package com.finops.gateway.config;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Rejects JWTs missing the {@code sub} claim at the Spring WebFlux security perimeter.
 *
 * <p>Without this validator, a Keycloak lightweight access token (lacking {@code sub})
 * passes cryptographic validation successfully — the request is authorized but the
 * caller's identity is unknown. This causes {@code null} {@code uploadedBy} values
 * to cascade through Kafka → JPA → SQL Error 23502 (NOT NULL violation).
 *
 * <p>By failing at the JWT validation stage, the gateway returns {@code 401 Unauthorized}
 * BEFORE any controller code executes, preventing corrupted data entirely.
 *
 * <p><strong>Keycloak 25+ context:</strong> The {@code sub} claim is injected via the
 * "Subject (sub)" protocol mapper bundled in the {@code basic} client scope.
 * If a client lacks this scope (or the lightweight access token toggle is OFF),
 * the access token omits {@code sub} entirely.
 *
 * @see <a href="https://github.com/keycloak/keycloak/issues/31082">Keycloak #31082</a>
 * @see <a href="https://github.com/keycloak/keycloak/issues/41098">Keycloak #41098</a>
 * @see <a href="https://openid.net/specs/openid-connect-core-1_0.html#ClaimStability">
 *      OIDC Core 1.0 §5.7 — Claim Stability</a>
 */
public class SubjectClaimValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error MISSING_SUBJECT = new OAuth2Error(
            "missing_subject",
            "JWT must contain a 'sub' claim for identity propagation. "
                    + "Ensure the 'basic' client scope is assigned in Keycloak "
                    + "and the Subject mapper has 'Add to lightweight access token' enabled.",
            "https://github.com/keycloak/keycloak/issues/31082");

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        String subject = jwt.getSubject();
        return (subject != null && !subject.trim().isEmpty())
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(MISSING_SUBJECT);
    }
}
