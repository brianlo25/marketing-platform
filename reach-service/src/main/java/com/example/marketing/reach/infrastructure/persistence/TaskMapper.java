package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.task.TaskStatus;
import com.example.marketing.reach.domain.task.TaskType;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/TaskMapper.xml}.
 */
@Mapper
public interface TaskMapper {

    int insert(TaskPO task);

    int update(@Param("t") TaskPO task, @Param("expectedVersion") int expectedVersion);

    int markDeleted(@Param("id") long id, @Param("expectedVersion") int expectedVersion, @Param("now") Instant now);

    TaskPO findById(@Param("id") long id);

    TaskStatus findStatus(@Param("id") long id);

    List<TaskPO> search(@Param("taskType") TaskType taskType, @Param("status") TaskStatus status,
                        @Param("channel") Channel channel, @Param("offset") int offset, @Param("limit") int limit);

    int count(@Param("taskType") TaskType taskType, @Param("status") TaskStatus status,
              @Param("channel") Channel channel);

    List<TaskPO> findDue(@Param("now") Instant now, @Param("limit") int limit);

    int countInProgressByTemplate(@Param("templateId") long templateId);

    List<TaskPO> findActiveEvents(@Param("triggerType") com.example.marketing.reach.domain.task.TriggerType type);

    List<TaskPO> findByGoalCampaign(@Param("campaignId") long campaignId);
}
