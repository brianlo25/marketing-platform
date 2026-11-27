package com.example.marketing.audience.domain.tag;

import java.util.List;

/**
 * A tag usable in rule trees (docs/design/02-erd.md section 2.1).
 *
 * @param enumValues ENUM options; for an ordered ENUM the list order is the value order
 */
public record TagDefinition(Long id, String code, String name, String description, TagCategory category,
                            TagDataType dataType, List<String> enumValues, boolean ordered, TagSource source,
                            boolean builtin, TagStatus status, int version) {

    public static final String CODE_PATTERN = "^[a-z][a-z0-9_]{1,63}$";

    public TagDefinition {
        enumValues = enumValues == null ? List.of() : List.copyOf(enumValues);
    }

    public boolean isActive() {
        return status == TagStatus.ACTIVE;
    }

    /**
     * @return position of {@code value} in the ENUM options, or -1
     */
    public int enumIndex(String value) {
        return enumValues.indexOf(value);
    }

    public TagDefinition withChanges(String newName, String newDescription, List<String> newEnumValues,
                                     TagStatus newStatus) {
        return new TagDefinition(id, code, newName, newDescription, category, dataType, newEnumValues, ordered,
                source, builtin, newStatus, version);
    }
}
