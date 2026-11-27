package com.example.marketing.common.idempotency;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Optional {@code Idempotency-Key} support for admin create APIs (docs/design/03-api.md section 0.5): the first
 * successful response is kept in Redis for 24 hours and returned for repeated requests with the same key.
 * Failed requests release the key so the client can retry.
 */
public class AdminIdempotency {

    static final String PROCESSING = "PROCESSING";
    private static final Duration TTL = Duration.ofHours(24);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final String serviceKey;

    /**
     * @param serviceKey service segment of the Redis key, e.g. {@code campaign}
     */
    public AdminIdempotency(StringRedisTemplate redis, ObjectMapper objectMapper, String serviceKey) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.serviceKey = serviceKey;
    }

    /**
     * Runs {@code action} at most once per admin and key.
     *
     * @param idempotencyKey header value; {@code null} or blank runs the action without idempotency
     * @param resultType     type used to read a stored result back
     */
    public <T> T execute(String adminId, String idempotencyKey, Class<T> resultType, Supplier<T> action) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return action.get();
        }
        IdempotencyKeys.requireValid(idempotencyKey);
        String key = redisKey(adminId, idempotencyKey);
        Boolean acquired = redis.opsForValue().setIfAbsent(key, PROCESSING, TTL);
        if (!Boolean.TRUE.equals(acquired)) {
            return storedResult(key, resultType);
        }
        T result;
        try {
            result = action.get();
        } catch (RuntimeException e) {
            redis.delete(key);
            throw e;
        }
        redis.opsForValue().set(key, toJson(result), TTL);
        return result;
    }

    /**
     * {@code mkt:<service>:idem-admin:{adminId}:{key}} (docs/design/05-redis-keys.md).
     */
    public String redisKey(String adminId, String idempotencyKey) {
        return "mkt:" + serviceKey + ":idem-admin:" + adminId + ":" + idempotencyKey;
    }

    private <T> T storedResult(String key, Class<T> resultType) {
        String stored = redis.opsForValue().get(key);
        if (stored == null || PROCESSING.equals(stored)) {
            // null: the first request failed and released the key between our two calls; treat as in flight
            throw new BizException(CommonErrorCode.IDEMPOTENT_REQUEST_PROCESSING);
        }
        try {
            return objectMapper.readValue(stored, resultType);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored idempotent result is unreadable: " + key, e);
        }
    }

    private String toJson(Object result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Result is not serializable", e);
        }
    }
}
