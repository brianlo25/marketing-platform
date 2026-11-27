package com.example.marketing.audience.domain.tag;

import java.util.List;
import java.util.Optional;

/**
 * Persistence of tag definitions and custom tag values.
 */
public interface TagRepository {

    List<TagDefinition> findAll();

    Optional<TagDefinition> findByCode(String code);

    /**
     * @return {@code false} when the code already exists
     */
    boolean insert(TagDefinition tag);

    /**
     * Conditional on {@code tag.version()}.
     *
     * @return {@code false} on a version conflict
     */
    boolean update(TagDefinition tag);

    /**
     * Upserts custom values ({@code value == null} removes the user's value), in one batch.
     *
     * @param values typed values as produced by {@link TagValues}
     */
    void writeValues(TagDefinition tag, List<UserTagValue> values);

    /**
     * Custom tag value of one user and tag.
     */
    record UserTagValue(long userId, Object value) {
    }
}
