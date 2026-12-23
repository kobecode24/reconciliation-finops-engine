package com.finops.common.tenant;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reads the tenant from Keycloak's {@code organization} claim.
 *
 * <p>Keycloak sends {@code ["acme"]} or, when the mapper adds attributes,
 * {@code {"acme": {...}}}. A user in several organizations must log in to one of them:
 * more than one entry is treated as "no tenant" rather than picking one.
 */
public final class TenantClaim {

    public static final String CLAIM = "organization";

    /** The tenant ends up in object keys and topic names, so only safe characters are allowed. */
    private static final Pattern VALID = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}");

    private TenantClaim() {
    }

    public static Optional<String> from(Map<String, Object> claims) {
        Object claim = claims.get(CLAIM);
        Collection<?> aliases = switch (claim) {
            case Map<?, ?> map -> map.keySet();
            case Collection<?> list -> list;
            case String alias -> java.util.List.of(alias);
            case null, default -> java.util.List.of();
        };
        if (aliases.size() != 1) {
            return Optional.empty();
        }
        return Optional.of(String.valueOf(aliases.iterator().next())).filter(TenantClaim::isValid);
    }

    public static boolean isValid(String tenant) {
        return tenant != null && VALID.matcher(tenant).matches();
    }
}
