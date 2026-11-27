package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.SkipReason;
import lombok.Getter;
import lombok.Setter;

/**
 * One group of the task report aggregation.
 */
@Getter
@Setter
public class StatusCountPO {

    private MessageStatus status;
    private SkipReason skipReason;
    private long count;
    private long sent;
    private long delivered;
    private long opened;
    private long clicked;
}
