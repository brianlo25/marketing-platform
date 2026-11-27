package com.example.marketing.audience.domain.tag;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Tag definitions by code, used to validate and evaluate rule trees.
 */
public final class TagCatalog {

    private final Map<String, TagDefinition> byCode = new LinkedHashMap<>();

    public TagCatalog(Collection<TagDefinition> tags) {
        tags.forEach(tag -> byCode.put(tag.code(), tag));
    }

    public Optional<TagDefinition> find(String code) {
        return Optional.ofNullable(code == null ? null : byCode.get(code));
    }

    public Collection<TagDefinition> all() {
        return byCode.values();
    }
}
