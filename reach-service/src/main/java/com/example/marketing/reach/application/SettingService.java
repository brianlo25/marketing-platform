package com.example.marketing.reach.application;

import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.reach.domain.port.ChannelRateLimiter;
import com.example.marketing.reach.domain.port.ReachCaches;
import com.example.marketing.reach.domain.setting.ChannelRateLimits;
import com.example.marketing.reach.domain.setting.SettingRepository;
import com.example.marketing.reach.domain.template.Channel;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Global reach settings (docs/design/03-api.md section 3.3). M4: channel rate limits, applied to the cluster-wide
 * limiters right away; frequency caps and quiet hours follow in M5.
 */
@Service
public class SettingService {

    private static final TypeReference<Map<String, Integer>> RATES = new TypeReference<>() {
    };

    private final SettingRepository settings;
    private final ReachCaches caches;
    private final ChannelRateLimiter rateLimiter;
    private final AuditLogWriter auditLog;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SettingService(SettingRepository settings, ReachCaches caches, ChannelRateLimiter rateLimiter,
                          AuditLogWriter auditLog, ObjectMapper objectMapper, TransactionTemplate tx, Clock clock) {
        this.settings = settings;
        this.caches = caches;
        this.rateLimiter = rateLimiter;
        this.auditLog = auditLog;
        this.objectMapper = objectMapper;
        this.tx = tx;
        this.clock = clock;
    }

    public ChannelRateLimits channelRateLimits() {
        String json = caches.setting(SettingRepository.CHANNEL_RATE_LIMIT,
                        () -> settings.find(SettingRepository.CHANNEL_RATE_LIMIT))
                .orElseThrow(() -> new IllegalStateException("channel_rate_limit setting is missing"));
        try {
            Map<Channel, Integer> rates = new EnumMap<>(Channel.class);
            objectMapper.readValue(json, RATES).forEach((key, value) -> {
                Channel channel = Channel.parse(key);
                if (channel != null) {
                    rates.put(channel, value);
                }
            });
            return new ChannelRateLimits(rates);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable channel_rate_limit setting", e);
        }
    }

    /** Start-up: limiters get the stored rates unless Redis already has them. */
    public void initializeRateLimiters() {
        rateLimiter.initialize(channelRateLimits().rates());
    }

    public ChannelRateLimits updateChannelRateLimits(AdminPrincipal admin, Map<Channel, Integer> rates) {
        ChannelRateLimits limits = new ChannelRateLimits(rates);
        Map<String, Integer> json = new java.util.LinkedHashMap<>();
        limits.rates().forEach((channel, rate) -> json.put(channel.name(), rate));
        tx.executeWithoutResult(s -> {
            settings.save(SettingRepository.CHANNEL_RATE_LIMIT, write(json), admin.adminId(),
                    clock.instant().truncatedTo(ChronoUnit.MILLIS));
            auditLog.write(admin, "REACH_SETTING_UPDATE", "REACH_SETTING", SettingRepository.CHANNEL_RATE_LIMIT,
                    json);
        });
        caches.evictSetting(SettingRepository.CHANNEL_RATE_LIMIT);
        rateLimiter.apply(limits.rates());
        return limits;
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
