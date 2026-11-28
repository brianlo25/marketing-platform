package com.example.marketing.reach.interfaces.mq;

import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.reach.ShardDispatchEvent;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import com.example.marketing.reach.application.DispatchService;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_REACH_DISPATCH}: one shard per message (docs/design/01-architecture.md section 3.6). Idempotent:
 * {@code uk_dedup_key}, PENDING-only sends with a claim, and the shard is counted once.
 */
@Component
@RocketMQMessageListener(topic = MqTopics.REACH_DISPATCH, consumerGroup = ConsumerGroups.REACH_DISPATCH,
        consumeThreadNumber = 16,
        selectorExpression = ShardDispatchEvent.TAG, maxReconsumeTimes = 5)
public class DispatchListener extends EnvelopeListener<ShardDispatchEvent> {

    private final DispatchService dispatch;

    public DispatchListener(MqConsumerSupport support, DispatchService dispatch) {
        super(ShardDispatchEvent.class, support);
        this.dispatch = dispatch;
    }

    @Override
    protected void handle(MqEnvelope<ShardDispatchEvent> envelope, MessageExt message) {
        ShardDispatchEvent shard = envelope.payload();
        if (shard.taskId() == null || shard.executionId() == null || shard.userIds() == null
                || shard.userIds().isEmpty()) {
            throw new NonRetryableMessageException("Shard without task, execution or users");
        }
        dispatch.process(shard.taskId(), shard.executionId(), shard.shardNo(), shard.userIds());
    }
}
