package com.example.marketing.reach.interfaces.mq;

import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.reach.ReachRecordChangedEvent;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import com.example.marketing.reach.domain.port.ReachRecordIndex;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_REACH_ES_SYNC}: refreshes the {@code mkt_reach_record} documents of changed messages (ADR-0008).
 */
@Component
@RocketMQMessageListener(topic = MqTopics.REACH_RECORD_CHANGED, consumerGroup = ConsumerGroups.REACH_ES_SYNC,
        consumeThreadNumber = 4,
        maxReconsumeTimes = 16)
public class RecordIndexListener extends EnvelopeListener<ReachRecordChangedEvent> {

    private final ReachRecordIndex index;

    public RecordIndexListener(MqConsumerSupport support, ReachRecordIndex index) {
        super(ReachRecordChangedEvent.class, support);
        this.index = index;
    }

    @Override
    protected void handle(MqEnvelope<ReachRecordChangedEvent> envelope, MessageExt message) {
        if (envelope.payload().messageIds() == null || envelope.payload().messageIds().isEmpty()) {
            throw new NonRetryableMessageException("Record change without message ids");
        }
        index.index(envelope.payload().messageIds());
    }
}
