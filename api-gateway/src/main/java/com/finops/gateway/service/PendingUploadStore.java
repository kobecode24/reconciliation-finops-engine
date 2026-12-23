package com.finops.gateway.service;

import com.finops.gateway.dto.ClaimCheckEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.UUID;

/**
 * Uploads between "initiate" and "confirm". Kept in Redis because the two calls can reach
 * different gateway instances.
 */
@Component
@RequiredArgsConstructor
public class PendingUploadStore {

    /** Slightly longer than the pre-signed URL lives. */
    private static final Duration TTL = ClaimCheckService.PRESIGN_EXPIRY.plusMinutes(5);

    private final ReactiveStringRedisTemplate redis;
    private final JsonMapper jsonMapper;

    public Mono<Void> save(ClaimCheckEvent event) {
        return redis.opsForValue()
                .set(key(event.batchId()), jsonMapper.writeValueAsString(event), TTL)
                .then();
    }

    public Mono<ClaimCheckEvent> find(UUID batchId) {
        return redis.opsForValue().get(key(batchId))
                .map(json -> jsonMapper.readValue(json, ClaimCheckEvent.class));
    }

    public Mono<Void> delete(UUID batchId) {
        return redis.delete(key(batchId)).then();
    }

    private static String key(UUID batchId) {
        return "upload:pending:" + batchId;
    }
}
