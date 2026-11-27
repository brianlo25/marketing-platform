package com.example.marketing.audience.infrastructure.es;

import com.example.marketing.audience.domain.behavior.BehaviorRepository;
import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.rule.BehaviorStats;
import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.audience.infrastructure.persistence.TagMapper;
import com.example.marketing.audience.infrastructure.persistence.UserTagValuePO;
import com.example.marketing.common.es.EsDocument;
import com.example.marketing.common.time.BusinessClock;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Builds {@code mkt_user_profile} documents from MySQL (docs/design/06-es-index.md section 1.1): profile, all
 * custom tag values and the behaviour days of the last 90 business days.
 */
@Component
public class UserProfileDocuments {

    public static final String ALIAS = "mkt_user_profile";
    public static final int BEHAVIOR_DAYS = 90;

    private final TagMapper tags;
    private final BehaviorRepository behavior;

    public UserProfileDocuments(TagMapper tags, BehaviorRepository behavior) {
        this.tags = tags;
        this.behavior = behavior;
    }

    /**
     * @param readAt when the profiles were read; the document version (ADR-0008)
     */
    public List<EsDocument> build(List<UserProfile> profiles, Instant readAt) {
        if (profiles.isEmpty()) {
            return List.of();
        }
        List<Long> ids = profiles.stream().map(UserProfile::userId).toList();
        Map<Long, List<Map<String, Object>>> tagDocs = new HashMap<>();
        for (UserTagValuePO row : tags.findAllValues(ids)) {
            tagDocs.computeIfAbsent(row.getUserId(), id -> new ArrayList<>()).add(tag(row));
        }
        LocalDate today = BusinessClock.bizDate(readAt);
        Map<Long, BehaviorStats> stats = behavior.load(ids, EnumSet.allOf(BehaviorEventType.class),
                today.minusDays(BEHAVIOR_DAYS - 1L));
        List<EsDocument> documents = new ArrayList<>(profiles.size());
        for (UserProfile profile : profiles) {
            Map<String, Object> source = new LinkedHashMap<>();
            source.put("userId", profile.userId());
            putIfPresent(source, "memberLevel", profile.memberLevel() == null ? null : profile.memberLevel().name());
            putIfPresent(source, "gender", profile.gender());
            putIfPresent(source, "birthDate", profile.birthDate() == null ? null : profile.birthDate().toString());
            putIfPresent(source, "city", profile.city());
            if (profile.registerAt() != null) {
                source.put("registerAt", profile.registerAt().toString());
                source.put("registerDate", BusinessClock.bizDate(profile.registerAt()).toString());
            }
            source.put("totalOrderCount", profile.totalOrderCount());
            source.put("tags", tagDocs.getOrDefault(profile.userId(), List.of()));
            List<Map<String, Object>> days = new ArrayList<>();
            BehaviorStats userStats = stats.get(profile.userId());
            if (userStats != null) {
                userStats.forEachDay((type, date, count, amount) -> {
                    Map<String, Object> day = new LinkedHashMap<>();
                    day.put("type", type.name());
                    day.put("date", date.toString());
                    day.put("count", count);
                    day.put("amount", amount == null ? BigDecimal.ZERO : amount);
                    days.add(day);
                });
            }
            source.put("behaviors", days);
            source.put("syncedAt", readAt.toString());
            documents.add(new EsDocument(Long.toString(profile.userId()), readAt.toEpochMilli(), source));
        }
        return documents;
    }

    private static Map<String, Object> tag(UserTagValuePO row) {
        Map<String, Object> tag = new LinkedHashMap<>();
        tag.put("code", row.getTagCode());
        Object value = row.typedValue();
        if (value instanceof String s) {
            tag.put("str", s);
        } else if (value instanceof BigDecimal n) {
            tag.put("num", n);
        } else if (value instanceof Boolean b) {
            tag.put("bool", b);
        } else if (value instanceof LocalDate d) {
            tag.put("date", d.toString());
        }
        return tag;
    }

    private static void putIfPresent(Map<String, Object> source, String field, Object value) {
        if (value != null) {
            source.put(field, value);
        }
    }
}
