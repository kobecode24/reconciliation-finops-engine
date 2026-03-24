package com.finops.gateway.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Reverse proxy controller — forwards audit queries from the API Gateway
 * (port 8080) to the Audit Service (port 8083).
 *
 * <p>All audit endpoints are GET-only (read-only immutable log).
 * Query parameters are forwarded as-is using the original request URI.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/audit")
public class AuditProxyController {

    private final WebClient auditWebClient;

    public AuditProxyController(@Qualifier("auditWebClient") WebClient auditWebClient) {
        this.auditWebClient = auditWebClient;
    }

    /**
     * GET /api/v1/audit → Audit Service GET /api/v1/audit
     *
     * <p>Paginated listing of all audit entries. Query params (page, size, etc.)
     * are forwarded transparently.
     */
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<String> listAuditLogs(ServerWebExchange exchange) {
        String query = exchange.getRequest().getURI().getRawQuery();
        String targetUri = "/api/v1/audit" + (query != null ? "?" + query : "");
        log.debug("Proxying GET {} → audit-service", targetUri);
        return auditWebClient.get()
                .uri(targetUri)
                .retrieve()
                .bodyToMono(String.class)
                .onErrorResume(this::handleAuditError);
    }

    /**
     * GET /api/v1/audit/entity/{entityType}/{entityId}
     * → Audit Service GET /api/v1/audit/entity/{entityType}/{entityId}
     */
    @GetMapping(value = "/entity/{entityType}/{entityId}", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<String> getByEntity(
            @PathVariable String entityType,
            @PathVariable String entityId,
            ServerWebExchange exchange) {
        String query = exchange.getRequest().getURI().getRawQuery();
        String targetUri = "/api/v1/audit/entity/" + entityType + "/" + entityId
                + (query != null ? "?" + query : "");
        log.debug("Proxying GET {} → audit-service", targetUri);
        return auditWebClient.get()
                .uri(targetUri)
                .retrieve()
                .bodyToMono(String.class)
                .onErrorResume(this::handleAuditError);
    }

    /**
     * GET /api/v1/audit/actor/{actor}
     * → Audit Service GET /api/v1/audit/actor/{actor}
     */
    @GetMapping(value = "/actor/{actor}", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<String> getByActor(
            @PathVariable String actor,
            ServerWebExchange exchange) {
        String query = exchange.getRequest().getURI().getRawQuery();
        String targetUri = "/api/v1/audit/actor/" + actor
                + (query != null ? "?" + query : "");
        log.debug("Proxying GET {} → audit-service", targetUri);
        return auditWebClient.get()
                .uri(targetUri)
                .retrieve()
                .bodyToMono(String.class)
                .onErrorResume(this::handleAuditError);
    }

    // ── Error Handling ───────────────────────────────────────────

    private Mono<String> handleAuditError(Throwable ex) {
        if (ex instanceof WebClientResponseException wcex) {
            log.warn("Audit service responded with error: status={}, body={}",
                    wcex.getStatusCode(), wcex.getResponseBodyAsString());
            throw new ResponseStatusException(
                    (HttpStatus) wcex.getStatusCode(),
                    wcex.getResponseBodyAsString());
        }
        log.error("Audit service unreachable: {}", ex.getMessage());
        throw new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Audit service is unavailable");
    }
}
