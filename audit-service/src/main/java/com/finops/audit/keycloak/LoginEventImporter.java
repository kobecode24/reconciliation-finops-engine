package com.finops.audit.keycloak;

import com.finops.audit.domain.entity.AuditLog;
import com.finops.audit.domain.enums.AuditAction;
import com.finops.audit.service.AuditService;
import com.finops.common.tenant.TenantClaim;
import com.finops.common.tenant.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Copies logins, failed logins and logouts from Keycloak to the audit log.
 *
 * <p>Reads the events of the last minutes again on every run; the audit log ignores those it
 * already has. That way an event is not missed after a restart or a short outage.
 */
@Slf4j
@Component
@ConditionalOnProperty("audit.keycloak.enabled")
public class LoginEventImporter {

    private static final Duration LOOK_BACK = Duration.ofMinutes(30);
    private static final int MAX_EVENTS = 1000;

    private static final Map<String, AuditAction> ACTIONS = Map.of(
            "LOGIN", AuditAction.LOGIN,
            "LOGIN_ERROR", AuditAction.LOGIN_FAILED,
            "LOGOUT", AuditAction.LOGOUT);

    private final AuditService auditService;
    private final RestClient keycloak;
    private final String realm;
    private final String clientId;
    private final String clientSecret;

    public LoginEventImporter(AuditService auditService, RestClient.Builder builder,
                              @Value("${audit.keycloak.url}") String url,
                              @Value("${audit.keycloak.realm}") String realm,
                              @Value("${audit.keycloak.client-id}") String clientId,
                              @Value("${audit.keycloak.client-secret}") String clientSecret) {
        this.auditService = auditService;
        this.keycloak = builder.baseUrl(url).build();
        this.realm = realm;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
    }

    @Scheduled(fixedDelayString = "${audit.keycloak.interval}")
    public void importEvents() {
        String token = fetchToken();
        List<LoginEvent> events = keycloak.get()
                .uri(uri -> uri.path("/admin/realms/{realm}/events")
                        .queryParam("type", ACTIONS.keySet().toArray())
                        .queryParam("dateFrom", Instant.now().minus(LOOK_BACK).toEpochMilli())
                        .queryParam("max", MAX_EVENTS)
                        .build(realm))
                .headers(headers -> headers.setBearerAuth(token))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { });
        if (events == null) {
            return; // an answer without a body, the next one comes soon
        }

        for (LoginEvent event : events) {
            if (event.userId() == null) {
                continue; // unknown user name: belongs to no tenant
            }
            tenantOf(event.userId(), token).ifPresent(tenant -> TenantContext.run(tenant, () ->
                    auditService.append(AuditLog.builder()
                            .tenantId(tenant)
                            .eventId(event.id())
                            .eventType("USER_" + event.type())
                            .entityType("User")
                            .entityId(event.userId())
                            .action(ACTIONS.get(event.type()))
                            .actor(event.userId().toString())
                            .ipAddress(event.ipAddress())
                            .metadata(event.error() == null ? null : Map.of("error", event.error()))
                            .createdAt(Instant.ofEpochMilli(event.time()))
                            .build())));
        }
    }

    private String fetchToken() {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        Map<String, Object> response = keycloak.post()
                .uri("/realms/{realm}/protocol/openid-connect/token", realm)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(new ParameterizedTypeReference<>() { });
        return Optional.ofNullable(response).map(answer -> (String) answer.get("access_token"))
                .orElseThrow(() -> new IllegalStateException("Keycloak answered without a token"));
    }

    private Optional<String> tenantOf(UUID userId, String token) {
        List<Organization> organizations = keycloak.get()
                .uri("/admin/realms/{realm}/organizations/members/{user}/organizations", realm, userId)
                .headers(headers -> headers.setBearerAuth(token))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { });
        return organizations != null && organizations.size() == 1
                ? Optional.of(organizations.getFirst().alias()).filter(TenantClaim::isValid)
                : Optional.empty();
    }

    record LoginEvent(UUID id, long time, String type, UUID userId, String ipAddress, String error) {
    }

    record Organization(String alias) {
    }
}
