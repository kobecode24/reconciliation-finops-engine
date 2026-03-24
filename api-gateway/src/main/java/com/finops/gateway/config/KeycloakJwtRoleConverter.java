package com.finops.gateway.config;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Converts Keycloak's {@code realm_access.roles} JWT claim into Spring Security
 * {@link GrantedAuthority} entries prefixed with {@code ROLE_}.
 *
 * <p>Keycloak JWT structure:
 * <pre>
 * {
 *   "realm_access": {
 *     "roles": ["finops-analyst", "finops-admin"]
 *   }
 * }
 * </pre>
 *
 * <p>This converter maps each role to {@code ROLE_FINOPS_ANALYST}, {@code ROLE_FINOPS_ADMIN},
 * etc., allowing standard Spring Security {@code @PreAuthorize("hasRole('FINOPS_ADMIN')")}
 * annotations.
 */
@Component
public class KeycloakJwtRoleConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    @Override
    @SuppressWarnings("unchecked")
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess == null || !realmAccess.containsKey("roles")) {
            return Collections.emptyList();
        }

        List<String> roles = (List<String>) realmAccess.get("roles");

        return roles.stream()
                .map(role -> role.toUpperCase().replace("-", "_"))  // finops-analyst → FINOPS_ANALYST
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                .collect(Collectors.toList());
    }
}
