package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.behavior.BehaviorRepository;
import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.profile.UserProfileRepository;
import com.example.marketing.audience.domain.rule.BehaviorStats;
import com.example.marketing.audience.domain.rule.FactNeeds;
import com.example.marketing.audience.domain.rule.UserFacts;
import com.example.marketing.audience.domain.rule.UserFactsLoader;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * {@link UserFactsLoader} with three fixed queries per batch (ADR-0007): {@code user_profile}, the needed
 * {@code user_tag_value} rows and the needed {@code user_behavior_daily} rows within the largest window.
 */
@Component
public class MyBatisUserFactsLoader implements UserFactsLoader {

    private final UserProfileRepository profiles;
    private final TagMapper tags;
    private final BehaviorRepository behavior;

    public MyBatisUserFactsLoader(UserProfileRepository profiles, TagMapper tags, BehaviorRepository behavior) {
        this.profiles = profiles;
        this.tags = tags;
        this.behavior = behavior;
    }

    @Override
    public List<UserFacts> page(long afterUserId, int limit, FactNeeds needs, Integer sampleModulo, LocalDate today) {
        List<UserProfile> page = profiles.findPage(afterUserId, limit, sampleModulo);
        Map<Long, UserFacts> facts = enrich(page, needs, today);
        return page.stream().map(p -> facts.get(p.userId())).toList();
    }

    @Override
    public Map<Long, UserFacts> load(Collection<Long> userIds, FactNeeds needs, LocalDate today) {
        Map<Long, UserFacts> facts = enrich(profiles.findByIds(userIds), needs, today);
        Map<Long, UserFacts> result = new LinkedHashMap<>();
        for (Long userId : userIds) {
            result.put(userId, facts.getOrDefault(userId, UserFacts.unknown(userId)));
        }
        return result;
    }

    @Override
    public int countUsers() {
        return profiles.count();
    }

    private Map<Long, UserFacts> enrich(List<UserProfile> page, FactNeeds needs, LocalDate today) {
        Map<Long, UserFacts> result = new HashMap<>();
        if (page.isEmpty()) {
            return result;
        }
        List<Long> ids = page.stream().map(UserProfile::userId).toList();
        Map<Long, Map<String, Object>> custom = new HashMap<>();
        if (!needs.customTags().isEmpty()) {
            for (UserTagValuePO row : tags.findValues(ids, needs.customTags())) {
                custom.computeIfAbsent(row.getUserId(), id -> new HashMap<>()).put(row.getTagCode(), row.typedValue());
            }
        }
        Map<Long, BehaviorStats> stats = needs.needsBehavior()
                ? behavior.load(ids, needs.eventTypes(), today.minusDays(needs.maxWindowDays() - 1L))
                : Map.of();
        for (UserProfile profile : page) {
            result.put(profile.userId(), new UserFacts(profile.userId(), profile,
                    custom.getOrDefault(profile.userId(), Map.of()),
                    stats.getOrDefault(profile.userId(), BehaviorStats.EMPTY)));
        }
        return result;
    }
}
