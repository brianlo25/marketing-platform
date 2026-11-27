package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.reach.domain.template.Channel;
import com.example.marketing.reach.domain.template.MessageTemplate;
import com.example.marketing.reach.domain.template.TemplateRepository;
import java.time.Instant;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link TemplateRepository}.
 */
@Repository
public class MyBatisTemplateRepository implements TemplateRepository {

    private final TemplateMapper mapper;
    private final ReachPersistenceConverter converter;

    public MyBatisTemplateRepository(TemplateMapper mapper, ReachPersistenceConverter converter) {
        this.mapper = mapper;
        this.converter = converter;
    }

    @Override
    public void insert(MessageTemplate template) {
        mapper.insert(converter.toPO(template));
    }

    @Override
    public boolean update(MessageTemplate template, int expectedVersion) {
        return mapper.update(converter.toPO(template), expectedVersion) == 1;
    }

    @Override
    public boolean markDeleted(long id, int expectedVersion, Instant now) {
        return mapper.markDeleted(id, expectedVersion, now) == 1;
    }

    @Override
    public Optional<MessageTemplate> findById(long id) {
        return Optional.ofNullable(mapper.findById(id)).map(converter::toDomain);
    }

    @Override
    public PageResult<MessageTemplate> search(Channel channel, String keyword, PageQuery page) {
        String like = Likes.escape(keyword);
        int total = mapper.count(channel, like);
        if (total == 0) {
            return PageResult.empty(page.page(), page.size());
        }
        return new PageResult<>(mapper.search(channel, like, page.offset(), page.size()).stream()
                .map(converter::toDomain).toList(), total, page.page(), page.size());
    }
}
