package com.example.marketing.reach.domain.task;

import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import java.util.Map;

/**
 * Editable fields of a task (create and draft replacement).
 *
 * @param sendNow           scheduled tasks: start right after scheduling; {@code scheduleAt} is then ignored
 * @param messageTtlMinutes validity period from the planned send time; {@code null} = 1,440
 * @param triggerType       event tasks only
 * @param delayMinutes      CART_ABANDONED wait (10–1,440, default 30)
 * @param triggerCampaignId COUPON_EXPIRING: only coupons of this campaign (optional)
 * @param cooldownHours     event tasks: one message per user within this period (1–168, default 24)
 * @param activeFrom        event tasks: start of the active period (optional)
 * @param activeTo          event tasks: end of the active period (optional)
 */
public record TaskDraft(String name, TaskType taskType, Channel channel, Long templateId, Map<String, String> params,
                        Long audienceId, Instant scheduleAt, boolean sendNow, QuietPolicy quietPolicy,
                        Integer messageTtlMinutes, ConversionGoal conversionGoal, Long goalCampaignId,
                        TriggerType triggerType, Integer delayMinutes, Long triggerCampaignId,
                        Integer cooldownHours, Instant activeFrom, Instant activeTo) {

    /**
     * A scheduled-task draft.
     */
    public static TaskDraft scheduled(String name, Channel channel, Long templateId, Map<String, String> params,
                                      Long audienceId, Instant scheduleAt, boolean sendNow, QuietPolicy quietPolicy,
                                      Integer messageTtlMinutes, ConversionGoal conversionGoal,
                                      Long goalCampaignId) {
        return new TaskDraft(name, TaskType.SCHEDULED, channel, templateId, params, audienceId, scheduleAt, sendNow,
                quietPolicy, messageTtlMinutes, conversionGoal, goalCampaignId, null, null, null, null, null, null);
    }
}
