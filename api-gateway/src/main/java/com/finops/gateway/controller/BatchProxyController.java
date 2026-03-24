package com.finops.gateway.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;


/**
 * Reverse proxy controller — forwards batch read and confirm requests
 * from the API Gateway (port 8080) to the Reconciliation Worker (port 8081).
 *
 * <p>Why a proxy instead of direct frontend → worker calls?
 * <ul>
 *   <li>Single ingress point: the frontend only knows about the gateway</li>
 *   <li>Centralized security: gateway validates JWT before forwarding</li>
 *   <li>JWT propagation: the workerWebClient's ExchangeFilterFunction
 *       automatically copies the Authorization header</li>
 * </ul>
 *
 * <p>The proxy passes JSON responses through without deserialization — no DTOs
 * needed in the gateway. This keeps the gateway thin and avoids coupling to
 * the worker's response schema.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/batches")
@RequiredArgsConstructor
public class BatchProxyController {

    private final WebClient workerWebClient;

    /**
     * GET /api/v1/batches/stats → Worker GET /api/v1/batches/stats
     *
     * <p>Dashboard KPI statistics. Must be mapped before /{id} to avoid
     * "stats" being captured as a path variable.
     */
    @GetMapping(value = "/stats", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<String> getStats() {
        log.debug("Proxying GET /api/v1/batches/stats → worker");
        return workerWebClient.get()
                .uri("/api/v1/batches/stats")
                .retrieve()
                .bodyToMono(String.class)
                .onErrorResume(this::handleWorkerError);
    }

    /**
     * GET /api/v1/batches?page={page}&size={size}&status={status}
     * → Worker GET /api/v1/batches with same query params
     *
     * <p>Paginated batch listing. Query parameters are forwarded as-is.
     */
    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<String> listBatches(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status) {
        log.debug("Proxying GET /api/v1/batches?page={}&size={}&status={} → worker", page, size, status);
        return workerWebClient.get()
                .uri(uriBuilder -> {
                    uriBuilder.path("/api/v1/batches")
                            .queryParam("page", page)
                            .queryParam("size", size);
                    if (status != null) {
                        uriBuilder.queryParam("status", status);
                    }
                    return uriBuilder.build();
                })
                .retrieve()
                .bodyToMono(String.class)
                .onErrorResume(this::handleWorkerError);
    }

    /**
     * GET /api/v1/batches/{id} → Worker GET /api/v1/batches/{id}
     *
     * <p>Single batch detail view.
     */
    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<String> getBatch(@PathVariable String id) {
        log.debug("Proxying GET /api/v1/batches/{} → worker", id);
        return workerWebClient.get()
                .uri("/api/v1/batches/{id}", id)
                .retrieve()
                .bodyToMono(String.class)
                .onErrorResume(this::handleWorkerError);
    }

    // ── Error Handling ───────────────────────────────────────────

    /**
     * Maps WebClient errors to appropriate gateway responses.
     * - Worker 4xx errors → forwarded as-is (e.g. 404, 409)
     * - Worker unreachable → 503 Service Unavailable
     */
    private Mono<String> handleWorkerError(Throwable ex) {
        if (ex instanceof WebClientResponseException wcex) {
            // Forward worker's HTTP error status (404, 409, etc.)
            log.warn("Worker responded with error: status={}, body={}",
                    wcex.getStatusCode(), wcex.getResponseBodyAsString());
            throw new ResponseStatusException(
                    (HttpStatus) wcex.getStatusCode(),
                    wcex.getResponseBodyAsString());
        }
        // Connection refused, timeout, DNS failure → 503
        log.error("Worker unreachable: {}", ex.getMessage());
        throw new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Reconciliation worker is unavailable");
    }
}
