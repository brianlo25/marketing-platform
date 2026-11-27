package com.example.marketing.campaign.infrastructure.redis;

import com.example.marketing.campaign.domain.model.AudienceType;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.model.MemberLevel;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.participation.BlacklistEntry;
import com.example.marketing.campaign.domain.participation.BlacklistEntry.BlacklistType;
import com.example.marketing.campaign.domain.participation.CampaignSnapshot;
import com.example.marketing.campaign.domain.participation.CampaignSnapshot.PrizeMeta;
import com.example.marketing.campaign.domain.participation.Deduction;
import com.example.marketing.campaign.domain.participation.JournalEntry;
import com.example.marketing.campaign.domain.participation.ParticipationRequest;
import com.example.marketing.campaign.domain.port.ParticipationCache;
import com.example.marketing.common.time.BusinessClock;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis implementation of {@link ParticipationCache}.
 */
@Component
public class RedisParticipationCache implements ParticipationCache {

    /** Short claim so a crashed request does not block its key for a day; final outcomes are kept 24 hours. */
    static final Duration PROCESSING_TTL = Duration.ofSeconds(30);
    static final Duration OUTCOME_TTL = Duration.ofHours(24);
    static final Duration RATE_TTL = Duration.ofSeconds(2);
    static final Duration MUTEX_TTL = Duration.ofDays(366);
    static final Duration DAILY_TTL = Duration.ofHours(48);
    static final Duration STAGING_TTL = Duration.ofMinutes(5);
    private static final int LOAD_BATCH = 500;

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> PARTICIPATE = script("lua/participate.lua", List.class);
    private static final RedisScript<Long> REVERT = script("lua/revert.lua", Long.class);
    private static final RedisScript<Long> INCREASE_STOCK = script("lua/increase-stock.lua", Long.class);
    private static final RedisScript<Long> EXTEND = script("lua/extend.lua", Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public RedisParticipationCache(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<CampaignSnapshot> snapshot(long campaignId) {
        Map<Object, Object> meta = redis.opsForHash().entries(RedisKeys.meta(campaignId));
        if (meta.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new CampaignSnapshot(campaignId,
                CampaignStatus.valueOf(field(meta, "status")),
                PlayType.valueOf(field(meta, "playType")),
                Instant.ofEpochMilli(Long.parseLong(field(meta, "startAt"))),
                Instant.ofEpochMilli(Long.parseLong(field(meta, "endAt"))),
                Integer.parseInt(field(meta, "limitTotal")),
                Integer.parseInt(field(meta, "limitDaily")),
                "1".equals(field(meta, "hasBudget")),
                blankToNull(field(meta, "minMemberLevel"), MemberLevel::valueOf),
                "1".equals(field(meta, "newCustomerOnly")),
                blankToNull(field(meta, "audienceId"), Long::valueOf),
                blankToNull(field(meta, "audienceType"), AudienceType::valueOf),
                blankToNull(field(meta, "audienceVersion"), Integer::valueOf),
                blankToNull(field(meta, "audienceSnapshotId"), Long::valueOf),
                blankToNull(field(meta, "mutexGroup"), v -> v),
                prizes(field(meta, "prizes"))));
    }

    private List<PrizeMeta> prizes(String json) {
        try {
            List<Map<String, String>> items = objectMapper.readValue(json, new TypeReference<>() { });
            return items.stream().map(item -> new PrizeMeta(Long.parseLong(item.get("id")), item.get("name"),
                    CouponType.valueOf(item.get("couponType")), Integer.parseInt(item.get("probabilityBp")),
                    Long.parseLong(item.get("unitCostCents")))).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Unreadable prizes in campaign meta", e);
        }
    }

    @Override
    public Optional<String> claimIdempotency(long userId, String key) {
        String redisKey = RedisKeys.idempotency(userId, key);
        if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(redisKey, PROCESSING, PROCESSING_TTL))) {
            return Optional.empty();
        }
        // null: the claim expired or was released between the two calls; treat as still processing
        return Optional.of(Objects.requireNonNullElse(redis.opsForValue().get(redisKey), PROCESSING));
    }

    @Override
    public void storeIdempotency(long userId, String key, String value) {
        redis.opsForValue().set(RedisKeys.idempotency(userId, key), value, OUTCOME_TTL);
    }

    @Override
    public void releaseIdempotency(long userId, String key) {
        redis.delete(RedisKeys.idempotency(userId, key));
    }

    @Override
    public boolean isBlacklisted(BlacklistType type, String value, Instant now) {
        if (value == null) {
            return false;
        }
        Double expireAt = redis.opsForZSet().score(RedisKeys.blacklist(type.name()), value);
        return expireAt != null && expireAt > now.toEpochMilli();
    }

    @Override
    public long countRequest(long campaignId, long userId, long epochSecond) {
        String key = RedisKeys.rate(campaignId, userId, epochSecond);
        Long count = redis.opsForValue().increment(key);
        if (count != null && count == 1) {
            redis.expire(key, RATE_TTL);
        }
        return count == null ? 0 : count;
    }

    @Override
    public MutexClaim claimMutex(String group, long userId, long campaignId) {
        String key = RedisKeys.mutex(group, userId);
        String value = Long.toString(campaignId);
        if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, value, MUTEX_TTL))) {
            return MutexClaim.CLAIMED;
        }
        return value.equals(redis.opsForValue().get(key)) ? MutexClaim.HELD_BY_THIS_CAMPAIGN : MutexClaim.TAKEN;
    }

    @Override
    public void releaseMutex(String group, long userId, long campaignId) {
        String key = RedisKeys.mutex(group, userId);
        if (Long.toString(campaignId).equals(redis.opsForValue().get(key))) {
            redis.delete(key);
        }
    }

    @Override
    public long remainingStock(long campaignId, long prizeId) {
        String value = redis.opsForValue().get(RedisKeys.stock(campaignId, prizeId));
        return value == null ? -1 : Long.parseLong(value);
    }

    @Override
    public Long remainingBudgetCents(long campaignId) {
        String value = redis.opsForValue().get(RedisKeys.budget(campaignId));
        return value == null ? null : Long.parseLong(value);
    }

    @Override
    public int userTotal(long campaignId, long userId) {
        Object value = redis.opsForHash().get(RedisKeys.userTotal(campaignId), Long.toString(userId));
        return value == null ? 0 : Integer.parseInt(value.toString());
    }

    @Override
    public int userDaily(long campaignId, long userId, LocalDate bizDate) {
        Object value = redis.opsForHash().get(RedisKeys.userDaily(campaignId, BusinessClock.dateKey(bizDate)),
                Long.toString(userId));
        return value == null ? 0 : Integer.parseInt(value.toString());
    }

    @Override
    public Deduction deduct(ParticipationRequest request) {
        long campaignId = request.campaignId();
        List<String> keys = List.of(RedisKeys.meta(campaignId),
                RedisKeys.stock(campaignId, request.candidatePrizeId()),
                RedisKeys.budget(campaignId),
                RedisKeys.userTotal(campaignId),
                RedisKeys.userDaily(campaignId, BusinessClock.dateKey(request.bizDate())),
                RedisKeys.journal(campaignId),
                RedisKeys.journalIndex(campaignId));
        List<?> result = redis.execute(PARTICIPATE, keys,
                Long.toString(request.userId()),
                Long.toString(request.requestedAt().toEpochMilli()),
                Long.toString(request.participationId()),
                Long.toString(request.candidatePrizeId()),
                Long.toString(request.costCents()),
                request.bizDate().toString(),
                Long.toString(DAILY_TTL.toSeconds()),
                request.idempotencyKey(),
                request.playType().name());
        if (result == null || result.size() != 4) {
            throw new IllegalStateException("Unexpected participate.lua result " + result);
        }
        return new Deduction(Deduction.Code.valueOf(result.get(0).toString()),
                Integer.parseInt(result.get(1).toString()), Long.parseLong(result.get(2).toString()),
                Integer.parseInt(result.get(3).toString()));
    }

    @Override
    public Optional<JournalEntry> journal(long campaignId, long participationId) {
        Object value = redis.opsForHash().get(RedisKeys.journal(campaignId), Long.toString(participationId));
        return value == null ? Optional.empty() : Optional.of(JournalEntry.parse(participationId, value.toString()));
    }

    @Override
    public List<JournalEntry> journalBefore(long campaignId, Instant before, int limit) {
        Set<String> ids = redis.opsForZSet().rangeByScore(RedisKeys.journalIndex(campaignId), 0,
                before.toEpochMilli() - 1, 0, limit);
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Object> values = redis.opsForHash().multiGet(RedisKeys.journal(campaignId), new ArrayList<>(ids));
        List<JournalEntry> entries = new ArrayList<>();
        int i = 0;
        for (String id : ids) {
            Object value = values.get(i++);
            if (value == null) {
                // index entry without journal value (removed concurrently): drop the index entry
                redis.opsForZSet().remove(RedisKeys.journalIndex(campaignId), id);
            } else {
                entries.add(JournalEntry.parse(Long.parseLong(id), value.toString()));
            }
        }
        return entries;
    }

    @Override
    public List<JournalEntry> pendingJournal(long campaignId) {
        Map<Object, Object> all = redis.opsForHash().entries(RedisKeys.journal(campaignId));
        return all.entrySet().stream()
                .map(e -> JournalEntry.parse(Long.parseLong(e.getKey().toString()), e.getValue().toString()))
                .sorted(Comparator.comparing(JournalEntry::participatedAt))
                .toList();
    }

    @Override
    public void removeJournal(long campaignId, long participationId) {
        String id = Long.toString(participationId);
        redis.opsForHash().delete(RedisKeys.journal(campaignId), id);
        redis.opsForZSet().remove(RedisKeys.journalIndex(campaignId), id);
    }

    @Override
    public boolean revert(long campaignId, JournalEntry entry) {
        List<String> keys = List.of(RedisKeys.stock(campaignId, entry.prizeId()),
                RedisKeys.budget(campaignId),
                RedisKeys.userTotal(campaignId),
                RedisKeys.userDaily(campaignId, BusinessClock.dateKey(entry.bizDate())),
                RedisKeys.journal(campaignId),
                RedisKeys.journalIndex(campaignId));
        Long result = redis.execute(REVERT, keys, Long.toString(entry.participationId()));
        return result != null && result == 1;
    }

    @Override
    public long increaseStock(long campaignId, long prizeId, int delta) {
        Long result = redis.execute(INCREASE_STOCK, List.of(RedisKeys.stock(campaignId, prizeId)),
                Integer.toString(delta));
        return result == null ? -1 : result;
    }

    @Override
    public void decreaseStock(long campaignId, long prizeId, long amount) {
        String key = RedisKeys.stock(campaignId, prizeId);
        if (amount > 0 && Boolean.TRUE.equals(redis.hasKey(key))) {
            redis.opsForValue().decrement(key, amount);
        }
    }

    @Override
    public void decreaseBudget(long campaignId, long cents) {
        String key = RedisKeys.budget(campaignId);
        if (cents > 0 && Boolean.TRUE.equals(redis.hasKey(key))) {
            redis.opsForValue().decrement(key, cents);
        }
    }

    @Override
    public boolean raiseUserTotal(long campaignId, long userId, int count) {
        if (userTotal(campaignId, userId) >= count) {
            return false;
        }
        String key = RedisKeys.userTotal(campaignId);
        boolean existed = Boolean.TRUE.equals(redis.hasKey(key));
        redis.opsForHash().put(key, Long.toString(userId), Integer.toString(count));
        if (!existed) {
            // same expiry as the campaign meta (endAt + 7 days)
            Long metaTtl = redis.getExpire(RedisKeys.meta(campaignId), java.util.concurrent.TimeUnit.MILLISECONDS);
            redis.expire(key, Duration.ofMillis(metaTtl != null && metaTtl > 0 ? metaTtl : OUTCOME_TTL.toMillis()));
        }
        return true;
    }

    @Override
    public void loadUserTotals(long campaignId, Map<Long, Integer> totals, Instant expireAt) {
        String key = RedisKeys.userTotal(campaignId);
        List<Map.Entry<Long, Integer>> entries = new ArrayList<>(totals.entrySet());
        for (int from = 0; from < entries.size(); from += LOAD_BATCH) {
            List<Map.Entry<Long, Integer>> batch = entries.subList(from, Math.min(from + LOAD_BATCH, entries.size()));
            redis.executePipelined((RedisCallback<Object>) connection -> {
                byte[] rawKey = key.getBytes();
                for (Map.Entry<Long, Integer> e : batch) {
                    connection.hashCommands().hSetNX(rawKey, e.getKey().toString().getBytes(),
                            e.getValue().toString().getBytes());
                }
                return null;
            });
        }
        redis.expireAt(key, expireAt);
    }

    @Override
    public void extend(long campaignId, List<Long> prizeIds, Instant endAt, Instant expireAt) {
        List<String> keys = new ArrayList<>();
        keys.add(RedisKeys.meta(campaignId));
        prizeIds.forEach(prizeId -> keys.add(RedisKeys.stock(campaignId, prizeId)));
        keys.add(RedisKeys.budget(campaignId));
        keys.add(RedisKeys.userTotal(campaignId));
        keys.add(RedisKeys.journal(campaignId));
        keys.add(RedisKeys.journalIndex(campaignId));
        redis.execute(EXTEND, keys, Long.toString(endAt.toEpochMilli()), Long.toString(expireAt.toEpochMilli()));
    }

    @Override
    public void replaceBlacklist(BlacklistType type, List<BlacklistEntry> active) {
        String staging = RedisKeys.blacklistStaging(type.name());
        String target = RedisKeys.blacklist(type.name());
        if (active.isEmpty()) {
            redis.delete(target);
            return;
        }
        redis.delete(staging);
        Map<String, Double> scores = new HashMap<>();
        for (BlacklistEntry entry : active) {
            scores.put(entry.value(), entry.expireAt() == null ? Double.POSITIVE_INFINITY
                    : (double) entry.expireAt().toEpochMilli());
        }
        redis.opsForZSet().add(staging, scores.entrySet().stream()
                .map(e -> new org.springframework.data.redis.core.DefaultTypedTuple<>(e.getKey(), e.getValue()))
                .collect(java.util.stream.Collectors.toSet()));
        redis.expire(staging, STAGING_TTL);
        redis.rename(staging, target);
        // resident key (docs/design/05-redis-keys.md): the staging TTL must not carry over
        redis.persist(target);
    }

    private static String field(Map<Object, Object> meta, String name) {
        Object value = meta.get(name);
        if (value == null) {
            throw new IllegalStateException("Campaign meta lacks " + name);
        }
        return value.toString();
    }

    private static <T> T blankToNull(String value, java.util.function.Function<String, T> parse) {
        return value == null || value.isEmpty() ? null : parse.apply(value);
    }

    private static <T> RedisScript<T> script(String path, Class<T> type) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(type);
        return script;
    }
}
