package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.profile.UserProfileRepository;
import com.example.marketing.audience.domain.rule.FactNeeds;
import com.example.marketing.audience.domain.rule.UserFacts;
import com.example.marketing.audience.domain.rule.UserFactsLoader;
import com.example.marketing.audience.domain.rule.RuleEvaluator;
import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.audience.domain.tag.TagCategory;
import com.example.marketing.audience.domain.tag.TagDefinition;
import com.example.marketing.audience.domain.tag.TagRepository;
import com.example.marketing.audience.domain.tag.TagSource;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.time.BusinessClock;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * One user's tag values and recent behaviour (PRD AUD-011).
 */
@Service
public class UserTagQueryService {

    static final int BEHAVIOR_DAYS = 30;

    private final UserProfileRepository profiles;
    private final TagRepository tags;
    private final UserFactsLoader factsLoader;
    private final Clock clock;

    public UserTagQueryService(UserProfileRepository profiles, TagRepository tags, UserFactsLoader factsLoader,
                               Clock clock) {
        this.profiles = profiles;
        this.tags = tags;
        this.factsLoader = factsLoader;
        this.clock = clock;
    }

    public UserTags userTags(long userId) {
        UserProfile profile = profiles.findById(userId)
                .orElseThrow(() -> new BizException(CommonErrorCode.NOT_FOUND, "User " + userId + " not found"));
        List<TagDefinition> attributes = tags.findAll().stream()
                .filter(t -> t.category() == TagCategory.ATTRIBUTE).toList();
        Set<String> custom = attributes.stream().filter(t -> t.source() == TagSource.CUSTOM)
                .map(TagDefinition::code).collect(Collectors.toSet());
        Instant now = clock.instant();
        LocalDate today = BusinessClock.bizDate(now);
        UserFacts facts = factsLoader.load(List.of(userId),
                new FactNeeds(custom, EnumSet.allOf(BehaviorEventType.class), BEHAVIOR_DAYS), today).get(userId);
        Map<String, Object> values = new LinkedHashMap<>();
        for (TagDefinition tag : attributes) {
            Object value = RuleEvaluator.attributeValue(tag, facts, now, today);
            if (value != null) {
                values.put(tag.code(), value instanceof LocalDate d ? d.toString() : value);
            }
        }
        LocalDate from = today.minusDays(BEHAVIOR_DAYS - 1L);
        List<BehaviorSummary> behavior = new ArrayList<>();
        for (BehaviorEventType type : BehaviorEventType.values()) {
            behavior.add(new BehaviorSummary(type.name(), facts.behavior().count(type, from, today),
                    type.hasAmount() ? facts.behavior().amount(type, from, today) : null));
        }
        return new UserTags(profile.userId(), profile.sourceUpdatedAt(), values, BEHAVIOR_DAYS, behavior);
    }

    /**
     * @param tags     typed values by tag code (dates as {@code yyyy-MM-dd}); missing values are left out
     * @param behavior counts (and amounts) over the last {@code behaviorDays} business days
     */
    public record UserTags(long userId, Instant profileUpdatedAt, Map<String, Object> tags, int behaviorDays,
                           List<BehaviorSummary> behavior) {
    }

    public record BehaviorSummary(String eventType, long count, BigDecimal amount) {
    }
}
