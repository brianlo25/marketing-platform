package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.port.CampaignSettings;
import com.example.marketing.common.id.IdGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Reads {@code campaign_setting} with a short local cache (the participation path reads the rate limit on every
 * request); invalid or absent values fall back to the defaults. Other replicas see a change within the cache TTL.
 */
@Component
public class MyBatisCampaignSettings implements CampaignSettings {

    static final Duration CACHE_TTL = Duration.ofSeconds(30);
    private static final Logger log = LoggerFactory.getLogger(MyBatisCampaignSettings.class);

    private final CampaignSettingMapper mapper;
    private final ObjectMapper objectMapper;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    public MyBatisCampaignSettings(CampaignSettingMapper mapper, ObjectMapper objectMapper, IdGenerator idGenerator,
                                   Clock clock) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Override
    public BigDecimal freeShippingCost() {
        return number(FREE_SHIPPING_COST)
                .filter(n -> n.isNumber() && n.decimalValue().signum() > 0)
                .map(n -> n.decimalValue().setScale(2, RoundingMode.HALF_UP))
                .orElse(DEFAULT_FREE_SHIPPING_COST);
    }

    @Override
    public int participationUserQps() {
        return number(PARTICIPATION_USER_QPS)
                .filter(n -> n.canConvertToInt() && n.intValue() > 0)
                .map(JsonNode::intValue)
                .orElse(DEFAULT_PARTICIPATION_USER_QPS);
    }

    @Override
    public Optional<String> raw(String key) {
        Instant now = clock.instant();
        Cached cached = cache.get(key);
        if (cached != null && cached.expiresAt().isAfter(now)) {
            return Optional.ofNullable(cached.value());
        }
        String value = mapper.findValue(key);
        cache.put(key, new Cached(value, now.plus(CACHE_TTL)));
        return Optional.ofNullable(value);
    }

    @Override
    public void save(String key, String jsonValue, String updatedBy) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        mapper.upsert(idGenerator.nextId(), key, jsonValue, updatedBy, now);
        cache.remove(key);
    }

    private Optional<JsonNode> number(String key) {
        Optional<String> value = raw(key);
        if (value.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readTree(value.get()));
        } catch (JsonProcessingException e) {
            log.warn("Invalid {} setting {}, using the default", key, value.get());
            return Optional.empty();
        }
    }

    private record Cached(String value, Instant expiresAt) {
    }
}
