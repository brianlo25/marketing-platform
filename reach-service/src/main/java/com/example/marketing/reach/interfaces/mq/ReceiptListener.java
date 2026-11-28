package com.example.marketing.reach.interfaces.mq;

import com.example.marketing.api.mq.ConsumerGroups;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.reach.ReachReceiptEvent;
import com.example.marketing.common.mq.EnvelopeListener;
import com.example.marketing.common.mq.MqConsumerSupport;
import com.example.marketing.common.mq.MqEnvelope;
import com.example.marketing.common.mq.NonRetryableMessageException;
import com.example.marketing.reach.application.ReceiptService;
import com.example.marketing.reach.domain.message.ReceiptType;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.springframework.stereotype.Component;

/**
 * {@code GID_REACH_RECEIPT}: delivery receipts from the providers and opens / clicks from the app (PRD RCH-009,
 * 6.11). Idempotent: a receipt only moves a message to a higher rank.
 */
@Component
@RocketMQMessageListener(topic = MqTopics.REACH_RECEIPT, consumerGroup = ConsumerGroups.REACH_RECEIPT,
        consumeThreadNumber = 4,
        maxReconsumeTimes = 8)
public class ReceiptListener extends EnvelopeListener<ReachReceiptEvent> {

    private final ReceiptService receipts;

    public ReceiptListener(MqConsumerSupport support, ReceiptService receipts) {
        super(ReachReceiptEvent.class, support);
        this.receipts = receipts;
    }

    @Override
    protected void handle(MqEnvelope<ReachReceiptEvent> envelope, MessageExt message) {
        ReachReceiptEvent receipt = envelope.payload();
        ReceiptType type = ReceiptType.parse(receipt.type());
        if (receipt.messageId() == null || type == null) {
            throw new NonRetryableMessageException("Receipt without messageId or with type " + receipt.type());
        }
        receipts.apply(receipt.messageId(), type, receipt.occurredAt(), receipt.failReason());
    }
}
