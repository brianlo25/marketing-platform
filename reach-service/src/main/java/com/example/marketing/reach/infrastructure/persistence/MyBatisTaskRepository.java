package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.reach.domain.task.ReachTask;
import com.example.marketing.reach.domain.task.TaskRepository;
import com.example.marketing.reach.domain.task.TaskStatus;
import com.example.marketing.reach.domain.task.TaskType;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link TaskRepository}.
 */
@Repository
public class MyBatisTaskRepository implements TaskRepository {

    private final TaskMapper mapper;
    private final ReachPersistenceConverter converter;

    public MyBatisTaskRepository(TaskMapper mapper, ReachPersistenceConverter converter) {
        this.mapper = mapper;
        this.converter = converter;
    }

    @Override
    public void insert(ReachTask task) {
        mapper.insert(converter.toPO(task));
    }

    @Override
    public boolean update(ReachTask task, int expectedVersion) {
        return mapper.update(converter.toPO(task), expectedVersion) == 1;
    }

    @Override
    public boolean markDeleted(long id, int expectedVersion, Instant now) {
        return mapper.markDeleted(id, expectedVersion, now) == 1;
    }

    @Override
    public Optional<ReachTask> findById(long id) {
        return Optional.ofNullable(mapper.findById(id)).map(converter::toDomain);
    }

    @Override
    public Optional<TaskStatus> findStatus(long id) {
        return Optional.ofNullable(mapper.findStatus(id));
    }

    @Override
    public PageResult<ReachTask> search(TaskType type, TaskStatus status, Channel channel, PageQuery page) {
        int total = mapper.count(type, status, channel);
        if (total == 0) {
            return PageResult.empty(page.page(), page.size());
        }
        return new PageResult<>(mapper.search(type, status, channel, page.offset(), page.size()).stream()
                .map(converter::toDomain).toList(), total, page.page(), page.size());
    }

    @Override
    public List<ReachTask> findDue(Instant now, int limit) {
        return mapper.findDue(now, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public boolean templateInUse(long templateId) {
        return mapper.countInProgressByTemplate(templateId) > 0;
    }

    @Override
    public List<ReachTask> findActiveEvents(com.example.marketing.reach.domain.task.TriggerType triggerType) {
        return mapper.findActiveEvents(triggerType).stream().map(converter::toDomain).toList();
    }

    @Override
    public List<ReachTask> findByGoalCampaign(long campaignId) {
        return mapper.findByGoalCampaign(campaignId).stream().map(converter::toDomain).toList();
    }
}
