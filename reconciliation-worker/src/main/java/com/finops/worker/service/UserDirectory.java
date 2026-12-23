package com.finops.worker.service;

import com.finops.common.tenant.TenantContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Names and email addresses for the user ids that are stored with every action. Filled from the
 * tokens of the requests, so it knows everybody who used the application.
 */
@Service
public class UserDirectory {

    private final JdbcClient jdbc;
    /** What was stored last, to write only changes. */
    private final Map<String, User> known = new ConcurrentHashMap<>();

    public UserDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void remember(Jwt token) {
        String name = Optional.ofNullable(token.getClaimAsString("name"))
                .or(() -> Optional.ofNullable(token.getClaimAsString("preferred_username")))
                .orElse(token.getSubject());
        User user = new User(token.getSubject(), name, token.getClaimAsString("email"));
        String key = TenantContext.require() + "/" + user.id();
        if (user.equals(known.get(key))) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO users (id, name, email) VALUES (:id, :name, :email)
                        ON CONFLICT (tenant_id, id) DO UPDATE
                        SET name = EXCLUDED.name, email = EXCLUDED.email, seen_at = now()""")
                .param("id", user.id()).param("name", user.name()).param("email", user.email())
                .update();
        known.put(key, user);
    }

    public List<User> all() {
        return jdbc.sql("SELECT id, name, email FROM users ORDER BY name").query(User.class).list();
    }

    public Optional<String> emailOf(String userId) {
        return jdbc.sql("SELECT email FROM users WHERE id = :id AND email IS NOT NULL")
                .param("id", userId).query(String.class).optional();
    }

    public String nameOf(String userId) {
        return jdbc.sql("SELECT name FROM users WHERE id = :id")
                .param("id", userId).query(String.class).optional().orElse(userId);
    }

    public record User(String id, String name, String email) {
    }
}
