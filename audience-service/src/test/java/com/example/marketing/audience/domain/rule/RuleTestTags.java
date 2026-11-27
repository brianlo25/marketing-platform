package com.example.marketing.audience.domain.rule;

import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.audience.domain.tag.TagCatalog;
import com.example.marketing.audience.domain.tag.TagCategory;
import com.example.marketing.audience.domain.tag.TagDataType;
import com.example.marketing.audience.domain.tag.TagDefinition;
import com.example.marketing.audience.domain.tag.TagSource;
import com.example.marketing.audience.domain.tag.TagStatus;
import java.util.ArrayList;
import java.util.List;

/**
 * The built-in tags of Flyway V3 plus a few custom ones, for rule tests.
 */
final class RuleTestTags {

    private RuleTestTags() {
    }

    static TagDefinition attribute(long id, String code, TagDataType type, TagSource source, List<String> options,
                                   boolean ordered, TagStatus status) {
        return new TagDefinition(id, code, code, null, TagCategory.ATTRIBUTE, type, options, ordered, source,
                source != TagSource.CUSTOM, status, 0);
    }

    static TagCatalog catalog() {
        List<TagDefinition> tags = new ArrayList<>();
        tags.add(attribute(1, "member_level", TagDataType.ENUM, TagSource.PROFILE,
                List.of("NORMAL", "SILVER", "GOLD", "PLATINUM"), true, TagStatus.ACTIVE));
        tags.add(attribute(2, "gender", TagDataType.ENUM, TagSource.PROFILE, List.of("M", "F", "U"), false,
                TagStatus.ACTIVE));
        tags.add(attribute(3, "age", TagDataType.NUMBER, TagSource.DERIVED, null, false, TagStatus.ACTIVE));
        tags.add(attribute(4, "city", TagDataType.STRING, TagSource.PROFILE, null, false, TagStatus.ACTIVE));
        tags.add(attribute(5, "register_date", TagDataType.DATE, TagSource.DERIVED, null, false, TagStatus.ACTIVE));
        tags.add(attribute(6, "is_new_customer", TagDataType.BOOLEAN, TagSource.DERIVED, null, false,
                TagStatus.ACTIVE));
        tags.add(attribute(7, "total_order_count", TagDataType.NUMBER, TagSource.PROFILE, null, false,
                TagStatus.ACTIVE));
        tags.add(attribute(50, "vip_score", TagDataType.NUMBER, TagSource.CUSTOM, null, false, TagStatus.ACTIVE));
        tags.add(attribute(51, "likes_sport", TagDataType.BOOLEAN, TagSource.CUSTOM, null, false, TagStatus.ACTIVE));
        tags.add(attribute(52, "old_segment", TagDataType.STRING, TagSource.CUSTOM, null, false,
                TagStatus.DISABLED));
        long id = 101;
        for (BehaviorEventType type : BehaviorEventType.values()) {
            tags.add(new TagDefinition(id++, type.tagCode(), type.name(), null, TagCategory.BEHAVIOR,
                    TagDataType.NUMBER, null, false, TagSource.EVENT, true, TagStatus.ACTIVE, 0));
        }
        return new TagCatalog(tags);
    }
}
