package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.SkipReason;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code reach_message}.
 */
@Getter
@Setter
public class MessagePO {

    private Long id;
    private Long taskId;
    private Long executionId;
    private String dedupKey;
    private Long userId;
    private Channel channel;
    private MessageStatus status;
    private int statusRank;
    private SkipReason skipReason;
    private String failReason;
    private String title;
    private String content;
    private String link;
    private Instant planSendAt;
    private Instant expireAt;
    private Instant deferredUntil;
    private boolean freqCounted;
    private java.time.LocalDate freqBizDate;
    private boolean converted;
    private int retryCount;
    private Instant nextRetryAt;
    private String providerMsgId;
    private Instant sentAt;
    private Instant deliveredAt;
    private Instant openedAt;
    private Instant clickedAt;
    private Instant readAt;
    private Instant createdAt;
    private Instant updatedAt;
}
