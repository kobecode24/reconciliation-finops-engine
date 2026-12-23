package com.finops.common.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Remembers for a minute which tokens were verified. A browser sends the same token with every
 * request, and checking its signature each time took a quarter of the CPU under load.
 *
 * <p>Nothing gets weaker by it: a signed token is valid until it expires, and that is still checked
 * every time.
 */
public final class VerifiedTokens {

    private final Cache<String, Jwt> tokens = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(1)).maximumSize(10_000).build();

    public Optional<Jwt> find(String token) {
        return Optional.ofNullable(tokens.getIfPresent(token))
                .filter(jwt -> jwt.getExpiresAt() != null && Instant.now().isBefore(jwt.getExpiresAt()));
    }

    /** @param jwt the result of a successful check */
    public Jwt add(Jwt jwt) {
        tokens.put(jwt.getTokenValue(), jwt);
        return jwt;
    }
}
