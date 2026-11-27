package com.example.marketing.audience.infrastructure.redis;

import com.example.marketing.audience.domain.audience.AudienceVersion;
import com.example.marketing.audience.domain.port.AudienceCaches;
import com.example.marketing.audience.infrastructure.persistence.RuleTreeJson;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis implementation of {@link AudienceCaches}. Match results of a batch are read with one MGET and written
 * with one pipeline.
 */
@Component
public class RedisAudienceCaches implements AudienceCaches {

    static final Duration RULE_TTL = Duration.ofHours(1);
    static final Duration MATCH_TTL = Duration.ofSeconds(60);
    private static final Logger log = LoggerFactory.getLogger(RedisAudienceCaches.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final RuleTreeJson ruleTreeJson;

    public RedisAudienceCaches(StringRedisTemplate redis, ObjectMapper objectMapper, RuleTreeJson ruleTreeJson) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.ruleTreeJson = ruleTreeJson;
    }

    @Override
    public Optional<AudienceVersion> version(long audienceId, int versionNo,
                                             Supplier<Optional<AudienceVersion>> loader) {
        String key = RedisKeys.rule(audienceId, versionNo);
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return Optional.of(fromJson(cached));
            }
        } catch (DataAccessException | IllegalStateException e) {
            log.warn("Rule cache unavailable for audience {} v{}", audienceId, versionNo, e);
            return loader.get();
        }
        Optional<AudienceVersion> loaded = loader.get();
        loaded.ifPresent(version -> {
            try {
                redis.opsForValue().set(key, toJson(version), RULE_TTL);
            } catch (DataAccessException e) {
                log.warn("Cannot cache rule of audience {} v{}", audienceId, versionNo, e);
            }
        });
        return loaded;
    }

    @Override
    public Map<Long, Boolean> matches(long audienceId, String ref, Set<Long> userIds) {
        Map<Long, Boolean> result = new HashMap<>();
        if (userIds.isEmpty()) {
            return result;
        }
        List<Long> ids = new ArrayList<>(userIds);
        try {
            List<String> values = redis.opsForValue()
                    .multiGet(ids.stream().map(id -> RedisKeys.match(audienceId, ref, id)).toList());
            for (int i = 0; values != null && i < ids.size(); i++) {
                String value = values.get(i);
                if (value != null) {
                    result.put(ids.get(i), "1".equals(value));
                }
            }
        } catch (DataAccessException e) {
            log.warn("Match cache unavailable for audience {}", audienceId, e);
        }
        return result;
    }

    @Override
    public void putMatches(long audienceId, String ref, Map<Long, Boolean> results) {
        if (results.isEmpty()) {
            return;
        }
        try {
            redis.executePipelined((RedisCallback<Object>) connection -> {
                results.forEach((userId, matched) -> connection.stringCommands().setEx(
                        RedisKeys.match(audienceId, ref, userId).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        MATCH_TTL.toSeconds(),
                        (matched ? "1" : "0").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                return null;
            });
        } catch (DataAccessException e) {
            log.warn("Cannot cache match results of audience {}", audienceId, e);
        }
    }

    private String toJson(AudienceVersion version) {
        Map<String, Object> json = new HashMap<>();
        json.put("id", version.id() == null ? null : version.id().toString());
        json.put("audienceId", Long.toString(version.audienceId()));
        json.put("versionNo", version.versionNo());
        json.put("ruleTree", ruleTreeJson.write(version.ruleTree()));
        json.put("leafCount", version.leafCount());
        json.put("depth", version.depth());
        json.put("createdBy", version.createdBy());
        // strings only: the platform JSON module writes Long values as strings
        json.put("createdAt", version.createdAt() == null ? null : version.createdAt().toString());
        try {
            return objectMapper.writeValueAsString(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private AudienceVersion fromJson(String value) {
        try {
            Map<?, ?> json = objectMapper.readValue(value, Map.class);
            Object createdAt = json.get("createdAt");
            return new AudienceVersion(json.get("id") == null ? null : Long.parseLong(json.get("id").toString()),
                    Long.parseLong(json.get("audienceId").toString()), ((Number) json.get("versionNo")).intValue(),
                    ruleTreeJson.read((String) json.get("ruleTree")), ((Number) json.get("leafCount")).intValue(),
                    ((Number) json.get("depth")).intValue(), (String) json.get("createdBy"),
                    createdAt == null ? null : java.time.Instant.parse(createdAt.toString()));
        } catch (JsonProcessingException | RuntimeException e) {
            throw new IllegalStateException("Unreadable cached rule", e);
        }
    }
}
