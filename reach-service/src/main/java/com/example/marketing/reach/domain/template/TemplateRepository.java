package com.example.marketing.reach.domain.template;

import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import java.util.Optional;

/**
 * Template persistence; soft-deleted templates are invisible.
 */
public interface TemplateRepository {

    void insert(MessageTemplate template);

    /**
     * @return {@code false} on a version conflict or when the template is gone
     */
    boolean update(MessageTemplate template, int expectedVersion);

    boolean markDeleted(long id, int expectedVersion, java.time.Instant now);

    Optional<MessageTemplate> findById(long id);

    PageResult<MessageTemplate> search(Channel channel, String keyword, PageQuery page);
}
