package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.task.ConversionGoal;
import com.example.marketing.reach.domain.task.QuietPolicy;
import com.example.marketing.reach.domain.task.TaskStatus;
import com.example.marketing.reach.domain.task.TaskType;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code reach_task}; {@code params} is a JSON object.
 */
@Getter
@Setter
public class TaskPO {

    private Long id;
    private String name;
    private TaskType taskType;
    private Channel channel;
    private Long templateId;
    private String params;
    private TaskStatus status;
    private Long audienceId;
    private String audienceType;
    private Integer audienceVersion;
    private Long audienceSnapshotId;
    private boolean sendNow;
    private Instant scheduleAt;
    private QuietPolicy quietPolicy;
    private int messageTtlMinutes;
    private ConversionGoal conversionGoal;
    private Long goalCampaignId;
    private com.example.marketing.reach.domain.task.TriggerType triggerType;
    private Integer delayMinutes;
    private Long triggerCampaignId;
    private Integer cooldownHours;
    private Instant activeFrom;
    private Instant activeTo;
    private String createdBy;
    private Instant finishedAt;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
