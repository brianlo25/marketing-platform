package com.example.marketing.campaign.infrastructure.redis;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.port.CampaignCache;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis implementation of {@link CampaignCache}. Amounts are stored as integer cents; ids inside JSON are strings
 * because Lua's cjson would lose precision on 64-bit numbers.
 */
@Component
public class RedisCampaignCache implements CampaignCache {

    /** Keys outlive the campaign so late reconciliation and queries still find them (05-redis-keys). */
    static final Duration RETENTION_AFTER_END = Duration.ofDays(7);

    private static final RedisScript<Long> PREHEAT = script("lua/preheat.lua");
    private static final RedisScript<Long> SET_STATUS = script("lua/set-status.lua");

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RedisCampaignCache(StringRedisTemplate redis, ObjectMapper objectMapper, Clock clock) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public void preheat(Campaign campaign, PreheatBaseline baseline) {
        long id = campaign.getId();
        List<Prize> prizes = campaign.getPrizes();
        List<String> keys = new ArrayList<>();
        keys.add(RedisKeys.meta(id));
        keys.add(RedisKeys.budget(id));
        prizes.forEach(prize -> keys.add(RedisKeys.stock(id, prize.getId())));

        List<String> args = new ArrayList<>();
        args.add(Long.toString(campaign.getEndAt().plus(RETENTION_AFTER_END).toEpochMilli()));
        args.add(campaign.getBudgetAmount() == null ? ""
                : Long.toString(Math.max(0, toCents(campaign.getBudgetAmount()) - baseline.budgetUsedCents())));
        args.add(Integer.toString(prizes.size()));
        prizes.forEach(prize -> args.add(Long.toString(
                Math.max(0, prize.getStockTotal() - baseline.issuedByPrize().getOrDefault(prize.getId(), 0L)))));
        meta(campaign).forEach((field, value) -> {
            args.add(field);
            args.add(value);
        });
        redis.execute(PREHEAT, keys, args.toArray());
    }

    @Override
    public boolean isPreheated(Campaign campaign) {
        List<String> keys = new ArrayList<>();
        keys.add(RedisKeys.meta(campaign.getId()));
        campaign.getPrizes().forEach(prize -> keys.add(RedisKeys.stock(campaign.getId(), prize.getId())));
        Long existing = redis.countExistingKeys(keys);
        return existing != null && existing == keys.size();
    }

    @Override
    public void updateStatus(long campaignId, CampaignStatus status) {
        redis.execute(SET_STATUS, List.of(RedisKeys.meta(campaignId)), status.name());
    }

    @Override
    public Map<Long, Long> remainingStock(Campaign campaign) {
        List<Prize> prizes = campaign.getPrizes();
        if (prizes.isEmpty()) {
            return Map.of();
        }
        List<String> values = redis.opsForValue().multiGet(
                prizes.stream().map(prize -> RedisKeys.stock(campaign.getId(), prize.getId())).toList());
        Map<Long, Long> remaining = new LinkedHashMap<>();
        for (int i = 0; i < prizes.size(); i++) {
            String value = values == null ? null : values.get(i);
            if (value != null) {
                remaining.put(prizes.get(i).getId(), Long.parseLong(value));
            }
        }
        return remaining;
    }

    /**
     * Meta hash fields read by the participation path (05-redis-keys). Times are epoch millis; {@code ''} means
     * not set; {@code limitDaily = 0} means no daily limit.
     */
    Map<String, String> meta(Campaign campaign) {
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("status", campaign.getStatus().name());
        meta.put("playType", campaign.getPlayType().name());
        meta.put("startAt", Long.toString(campaign.getStartAt().toEpochMilli()));
        meta.put("endAt", Long.toString(campaign.getEndAt().toEpochMilli()));
        meta.put("limitTotal", Integer.toString(campaign.getLimitTotal()));
        meta.put("limitDaily", campaign.getLimitDaily() == null ? "0" : campaign.getLimitDaily().toString());
        meta.put("hasBudget", campaign.getBudgetAmount() == null ? "0" : "1");
        meta.put("minMemberLevel", campaign.getMinMemberLevel() == null ? "" : campaign.getMinMemberLevel().name());
        meta.put("newCustomerOnly", campaign.isNewCustomerOnly() ? "1" : "0");
        meta.put("audienceId", campaign.getAudienceId() == null ? "" : campaign.getAudienceId().toString());
        meta.put("audienceType", campaign.getAudienceType() == null ? "" : campaign.getAudienceType().name());
        meta.put("audienceVersion",
                campaign.getAudienceVersion() == null ? "" : campaign.getAudienceVersion().toString());
        meta.put("audienceSnapshotId",
                campaign.getAudienceSnapshotId() == null ? "" : campaign.getAudienceSnapshotId().toString());
        meta.put("mutexGroup", campaign.getMutexGroup() == null ? "" : campaign.getMutexGroup());
        meta.put("prizes", prizesJson(campaign.getPrizes()));
        meta.put("preheatVersion", Long.toString(clock.millis()));
        return meta;
    }

    private String prizesJson(List<Prize> prizes) {
        List<Map<String, String>> items = prizes.stream().map(prize -> {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("id", prize.getId().toString());
            item.put("name", prize.getName());
            item.put("couponType", prize.getCouponType().name());
            item.put("probabilityBp", prize.getProbabilityBp() == null ? "0" : prize.getProbabilityBp().toString());
            item.put("unitCostCents", Long.toString(toCents(prize.getUnitCost())));
            return item;
        }).toList();
        try {
            return objectMapper.writeValueAsString(items);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static long toCents(BigDecimal amount) {
        return amount == null ? 0 : amount.movePointRight(2).longValueExact();
    }

    private static RedisScript<Long> script(String path) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(Long.class);
        return script;
    }
}
