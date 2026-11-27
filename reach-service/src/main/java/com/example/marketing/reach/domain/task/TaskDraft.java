package com.example.marketing.reach.domain.task;

import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import java.util.Map;

/**
 * Editable fields of a task (create and draft replacement).
 *
 * @param sendNow           start right after scheduling; {@code scheduleAt} is then ignored
 * @param messageTtlMinutes validity period from the planned send time; {@code null} = 1,440
 */
public record TaskDraft(String name, TaskType taskType, Channel channel, Long templateId, Map<String, String> params,
                        Long audienceId, Instant scheduleAt, boolean sendNow, QuietPolicy quietPolicy,
                        Integer messageTtlMinutes, ConversionGoal conversionGoal, Long goalCampaignId) {
}
