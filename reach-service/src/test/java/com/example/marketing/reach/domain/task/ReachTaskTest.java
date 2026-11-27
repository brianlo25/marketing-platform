package com.example.marketing.reach.domain.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.common.error.BizException;
import com.example.marketing.reach.domain.ReachErrorCode;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Task validation and the scheduled-task state machine (PRD RCH-004, RCH-013, 6.10).
 */
class ReachTaskTest {

    private static final Instant NOW = Instant.parse("2026-11-28T02:00:00Z");
    private static final AudienceLock STATIC = new AudienceLock(AudienceLock.STATIC, null, 9L);

    @Test
    void draftsAreValidated() {
        assertCode(() -> draft(draftWith("EVENT", true, null, null, null)), ReachErrorCode.TASK_CONFIG_INVALID);
        assertCode(() -> draft(draftWith("SCHEDULED", false, null, null, null)), ReachErrorCode.TASK_CONFIG_INVALID);
        assertCode(() -> draft(draftWith("SCHEDULED", false, NOW.plusSeconds(30), null, null)),
                ReachErrorCode.SCHEDULE_TIME_INVALID);
        assertCode(() -> draft(draftWith("SCHEDULED", true, null, 0, null)), ReachErrorCode.TASK_CONFIG_INVALID);
        assertCode(() -> draft(TaskDraft.scheduled("t", Channel.SMS, 1L, Map.of(), 2L, null, true,
                null, null, ConversionGoal.CAMPAIGN_PARTICIPATION, null)), ReachErrorCode.TASK_CONFIG_INVALID);
        assertCode(() -> draft(TaskDraft.scheduled("t", Channel.SMS, 1L, Map.of("bad name", "v"),
                2L, null, true, null, null, null, null)), ReachErrorCode.TASK_CONFIG_INVALID);

        ReachTask task = draft(draftWith("SCHEDULED", true, NOW.plusSeconds(999), null, null));
        assertThat(task.getStatus()).isEqualTo(TaskStatus.DRAFT);
        assertThat(task.getScheduleAt()).as("send-now ignores scheduleAt").isNull();
        assertThat(task.getMessageTtlMinutes()).isEqualTo(1440);
        assertThat(task.getQuietPolicy()).isEqualTo(QuietPolicy.DEFER);
        assertThat(task.getConversionGoal()).isEqualTo(ConversionGoal.NONE);
        assertThat(task.expireAt(NOW)).isEqualTo(NOW.plus(Duration.ofDays(1)));
    }

    @Test
    void stateMachineAllowsOnlyTheDefinedTransitions() {
        ReachTask draft = draft(draftWith("SCHEDULED", false, NOW.plus(Duration.ofHours(1)), null, null));
        assertCode(() -> draft.start(NOW), ReachErrorCode.TASK_STATUS_INVALID);
        assertCode(() -> draft.pause(NOW), ReachErrorCode.TASK_STATUS_INVALID);
        assertCode(() -> draft.cancel(NOW), ReachErrorCode.TASK_STATUS_INVALID);

        assertCode(() -> draft.schedule(STATIC, NOW.plus(Duration.ofMinutes(59).plusSeconds(30))),
                ReachErrorCode.SCHEDULE_TIME_INVALID);
        ReachTask scheduled = draft.schedule(STATIC, NOW);
        assertThat(scheduled.getAudienceSnapshotId()).isEqualTo(9L);
        assertCode(() -> scheduled.change(draftWith("SCHEDULED", true, null, null, null), NOW),
                ReachErrorCode.TASK_STATUS_INVALID);
        assertCode(scheduled::requireDeletable, ReachErrorCode.TASK_STATUS_INVALID);
        assertThat(scheduled.pause(NOW).resume(false, NOW).getStatus()).as("P1: paused before it started")
                .isEqualTo(TaskStatus.SCHEDULED);
        assertThat(scheduled.cancel(NOW).getStatus()).isEqualTo(TaskStatus.CANCELLED);
        assertCode(() -> scheduled.activate(null, NOW), ReachErrorCode.TASK_STATUS_INVALID);

        ReachTask running = scheduled.start(NOW);
        ReachTask paused = running.pause(NOW);
        assertCode(() -> paused.complete(NOW), ReachErrorCode.TASK_STATUS_INVALID);
        assertThat(paused.resume(true, NOW).getStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(paused.cancel(NOW).getFinishedAt()).isEqualTo(NOW);
        assertThat(paused.fail(NOW).getStatus()).isEqualTo(TaskStatus.FAILED);
        ReachTask completed = running.complete(NOW);
        assertThat(completed.getStatus().finished()).isTrue();
        assertCode(() -> completed.cancel(NOW), ReachErrorCode.TASK_STATUS_INVALID);

        ReachTask sendNow = draft(draftWith("SCHEDULED", true, null, null, null)).schedule(STATIC, NOW);
        assertThat(sendNow.getScheduleAt()).as("due right away").isEqualTo(NOW);
    }

    @Test
    void eventTasksNeedATriggerAndFollowTheirOwnStates() {
        assertCode(() -> draft(eventDraft(null, null, null)), ReachErrorCode.TASK_CONFIG_INVALID);
        assertCode(() -> draft(eventDraft(TriggerType.CART_ABANDONED, 5, null)), ReachErrorCode.TASK_CONFIG_INVALID);
        assertCode(() -> draft(eventDraft(TriggerType.CART_ABANDONED, 30, 200)), ReachErrorCode.TASK_CONFIG_INVALID);
        ReachTask cart = draft(eventDraft(TriggerType.CART_ABANDONED, null, null));
        assertThat(cart.getDelayMinutes()).isEqualTo(30);
        assertThat(cart.cooldown()).isEqualTo(Duration.ofHours(24));
        assertThat(cart.getAudienceId()).as("event tasks may have no audience").isNull();
        assertCode(() -> cart.schedule(STATIC, NOW), ReachErrorCode.TASK_STATUS_INVALID);

        ReachTask active = cart.activate(null, NOW);
        assertThat(active.acceptsEventAt(NOW)).isTrue();
        ReachTask paused = active.pause(NOW);
        assertThat(paused.acceptsEventAt(NOW)).isFalse();
        assertThat(paused.resume(false, NOW).getStatus()).isEqualTo(TaskStatus.ACTIVE);
        assertThat(paused.end(NOW).getStatus()).isEqualTo(TaskStatus.ENDED);

        ReachTask windowed = draft(new TaskDraft("w", TaskType.EVENT, Channel.IN_APP, 1L, Map.of(), null, null,
                false, null, null, null, null, TriggerType.COUPON_EXPIRING, null, 9L, 48, NOW.plusSeconds(60),
                NOW.plusSeconds(3600))).activate(null, NOW);
        assertThat(windowed.getTriggerCampaignId()).isEqualTo(9L);
        assertThat(windowed.acceptsEventAt(NOW)).as("before activeFrom").isFalse();
        assertThat(windowed.acceptsEventAt(NOW.plusSeconds(120))).isTrue();
        assertThat(windowed.acceptsEventAt(NOW.plusSeconds(3600))).as("activeTo is exclusive").isFalse();
    }

    private static TaskDraft eventDraft(TriggerType trigger, Integer delay, Integer cooldown) {
        return new TaskDraft("加購提醒", TaskType.EVENT, Channel.APP_PUSH, 1L, Map.of(), null, null, false, null, null,
                null, null, trigger, delay, null, cooldown, null, null);
    }

    private static TaskDraft draftWith(String type, boolean sendNow, Instant scheduleAt, Integer ttl,
                                       ConversionGoal goal) {
        return new TaskDraft("雙 11", TaskType.valueOf(type), Channel.APP_PUSH, 1L, Map.of("campaignName", "x"), 2L,
                scheduleAt, sendNow, null, ttl, goal, null, null, null, null, null, null, null);
    }

    private static ReachTask draft(TaskDraft draft) {
        return ReachTask.draft(10L, draft, "op", NOW);
    }

    private static void assertCode(Runnable call, ReachErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
