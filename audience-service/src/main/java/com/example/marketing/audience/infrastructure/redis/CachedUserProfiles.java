package com.example.marketing.audience.infrastructure.redis;

import com.example.marketing.audience.domain.profile.MemberLevel;
import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.profile.UserProfileRepository;
import com.example.marketing.audience.domain.profile.UserProfileReader;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Eligibility reads of the profile with a 60-second Redis cache of the fields it needs
 * ({@code mkt:audience:user-basic:{userId}}); profile events evict the entry. Redis failures fall back to the DB.
 */
@Component
public class CachedUserProfiles implements UserProfileReader {

    static final Duration TTL = Duration.ofSeconds(60);
    private static final Logger log = LoggerFactory.getLogger(CachedUserProfiles.class);

    private final UserProfileRepository repository;
    private final StringRedisTemplate redis;

    public CachedUserProfiles(UserProfileRepository repository, StringRedisTemplate redis) {
        this.repository = repository;
        this.redis = redis;
    }

    @Override
    public Optional<UserProfile> basic(long userId) {
        String key = RedisKeys.userBasic(userId);
        try {
            Map<Object, Object> cached = redis.opsForHash().entries(key);
            if (!cached.isEmpty()) {
                return Optional.of(new UserProfile(userId, MemberLevel.valueOf(cached.get("memberLevel").toString()),
                        null, null, null, Instant.ofEpochMilli(Long.parseLong(cached.get("registerAt").toString())),
                        Integer.parseInt(cached.get("totalOrderCount").toString()), null));
            }
        } catch (DataAccessException e) {
            log.warn("User basic cache unavailable for {}", userId, e);
            return repository.findById(userId);
        }
        Optional<UserProfile> profile = repository.findById(userId);
        profile.ifPresent(p -> {
            try {
                redis.opsForHash().putAll(key, Map.of("memberLevel", p.memberLevel().name(),
                        "registerAt", Long.toString(p.registerAt().toEpochMilli()),
                        "totalOrderCount", Integer.toString(p.totalOrderCount())));
                redis.expire(key, TTL);
            } catch (DataAccessException e) {
                log.warn("Cannot cache user basic {}", userId, e);
            }
        });
        return profile;
    }

    @Override
    public void evict(long userId) {
        try {
            redis.delete(RedisKeys.userBasic(userId));
        } catch (DataAccessException e) {
            // stale for at most the TTL
            log.warn("Cannot evict user basic {}", userId, e);
        }
    }
}
