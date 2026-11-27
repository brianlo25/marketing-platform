package com.example.marketing.common.mq;

import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.core.annotation.AnnotatedElementUtils;

/**
 * Base class of every RocketMQ listener: subclasses add {@link RocketMQMessageListener} (one topic per consumer
 * group) and implement {@link #handle}. Envelope parsing, trace restore, retry and DLQ come from
 * {@link MqConsumerSupport}. {@link #handle} must be idempotent: delivery is at-least-once.
 */
public abstract class EnvelopeListener<T> implements RocketMQListener<MessageExt> {

    /** RocketMQ's default for concurrent consumers when {@code maxReconsumeTimes = -1}. */
    static final int DEFAULT_MAX_RECONSUME_TIMES = 16;

    private final Class<T> payloadType;
    private final MqConsumerSupport support;
    private final String consumerGroup;
    private final int maxReconsumeTimes;

    protected EnvelopeListener(Class<T> payloadType, MqConsumerSupport support) {
        this.payloadType = payloadType;
        this.support = support;
        RocketMQMessageListener annotation =
                AnnotatedElementUtils.findMergedAnnotation(getClass(), RocketMQMessageListener.class);
        this.consumerGroup = annotation == null ? getClass().getSimpleName() : annotation.consumerGroup();
        this.maxReconsumeTimes = annotation == null || annotation.maxReconsumeTimes() < 0
                ? DEFAULT_MAX_RECONSUME_TIMES : annotation.maxReconsumeTimes();
    }

    @Override
    public void onMessage(MessageExt message) {
        support.consume(consumerGroup, maxReconsumeTimes, message, payloadType, envelope -> handle(envelope, message));
    }

    protected abstract void handle(MqEnvelope<T> envelope, MessageExt message);

    protected String consumerGroup() {
        return consumerGroup;
    }
}
