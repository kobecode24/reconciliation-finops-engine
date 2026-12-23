package com.finops.gateway.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.security.Principal;
import java.util.List;

/**
 * Limits API calls per user and minute, counted in Redis so that all gateway instances share
 * the limit. If Redis is down requests pass: an outage of the limiter must not stop the API.
 *
 * <p>Created by {@link SecurityConfig} and not as a bean: Spring would add a {@code WebFilter} bean
 * to every request a second time.
 */
@Slf4j
@RequiredArgsConstructor
public class RateLimitFilter implements WebFilter {

    private static final int WINDOW_SECONDS = 60;

    /** Counting and setting the expiry in one step, so a counter can never live forever. */
    private static final RedisScript<Long> COUNT = RedisScript.of("""
            local n = redis.call('INCR', KEYS[1])
            if n == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
            return n
            """, Long.class);

    private final ReactiveStringRedisTemplate redis;
    private final long limit;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!exchange.getRequest().getPath().value().startsWith("/api/")) {
            return chain.filter(exchange);
        }
        return exchange.getPrincipal()
                .map(Principal::getName)
                .switchIfEmpty(Mono.fromSupplier(() -> remoteAddress(exchange)))
                .flatMap(this::count)
                .flatMap(count -> {
                    if (count <= limit) {
                        return chain.filter(exchange);
                    }
                    exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
                    exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER,
                            String.valueOf(WINDOW_SECONDS - currentSecond() % WINDOW_SECONDS));
                    return exchange.getResponse().setComplete();
                });
    }

    private Mono<Long> count(String client) {
        String key = "rate:" + client + ":" + currentSecond() / WINDOW_SECONDS;
        return redis.execute(COUNT, List.of(key), List.of(String.valueOf(WINDOW_SECONDS)))
                .next()
                .onErrorResume(e -> {
                    log.warn("Rate limiter unavailable, letting the request pass: {}", e.getMessage());
                    return Mono.just(0L);
                });
    }

    private static long currentSecond() {
        return System.currentTimeMillis() / 1000;
    }

    private static String remoteAddress(ServerWebExchange exchange) {
        var address = exchange.getRequest().getRemoteAddress();
        return address == null ? "unknown" : address.getAddress().getHostAddress();
    }
}
