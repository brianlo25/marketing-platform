package com.example.marketing.reach.interfaces.dto;

import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.task.ReachTask;
import com.example.marketing.reach.domain.task.TaskDraft;
import com.example.marketing.reach.domain.template.MessageTemplate;
import com.example.marketing.reach.interfaces.dto.ReachDtos.GoalResponse;
import com.example.marketing.reach.interfaces.dto.ReachDtos.InboxItem;
import com.example.marketing.reach.interfaces.dto.ReachDtos.TaskRequest;
import com.example.marketing.reach.interfaces.dto.ReachDtos.TaskResponse;
import com.example.marketing.reach.interfaces.dto.ReachDtos.TemplateResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

/**
 * Domain ↔ DTO conversion of the reach API.
 */
@Mapper
public interface ReachDtoMapper {

    TemplateResponse toResponse(MessageTemplate template);

    @Mapping(target = "conversionGoal", expression = "java(goal(task))")
    TaskResponse toResponse(ReachTask task);

    @Mapping(target = "messageId", source = "id")
    @Mapping(target = "read", expression = "java(message.getReadAt() != null)")
    InboxItem toInboxItem(ReachMessage message);

    default TaskDraft toDraft(TaskRequest request) {
        return new TaskDraft(request.name(), request.taskType(), request.channel(), request.templateId(),
                request.params(), request.audienceId(), request.scheduleAt(), request.sendNow(),
                request.quietPolicy(), request.messageTtlMinutes(),
                request.conversionGoal() == null ? null : request.conversionGoal().type(),
                request.conversionGoal() == null ? null : request.conversionGoal().campaignId());
    }

    default GoalResponse goal(ReachTask task) {
        return new GoalResponse(task.getConversionGoal(), task.getGoalCampaignId());
    }
}
