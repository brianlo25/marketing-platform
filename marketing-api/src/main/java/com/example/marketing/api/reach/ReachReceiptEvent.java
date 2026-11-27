package com.example.marketing.api.reach;

import java.time.Instant;

/**
 * Payload of {@code MKT_REACH_RECEIPT} (docs/design/04-mq.md section 4.2). Delivery results come from the mock
 * channel provider; opens and clicks from reach-service's app API. Tag = {@code type}, keys =
 * {@code {messageId}:{type}}.
 *
 * @param type          one of the {@code TYPE_*} constants
 * @param occurredAt    when the receipt happened at the source
 * @param providerMsgId provider reference (delivery receipts only)
 * @param failReason    why delivery failed ({@link #TYPE_DELIVERY_FAILED} only)
 */
public record ReachReceiptEvent(Long messageId, String type, Instant occurredAt, String providerMsgId,
                                String failReason) {

    public static final String TYPE_DELIVERED = "DELIVERED";
    public static final String TYPE_DELIVERY_FAILED = "DELIVERY_FAILED";
    public static final String TYPE_OPENED = "OPENED";
    public static final String TYPE_CLICKED = "CLICKED";

    public String key() {
        return messageId + ":" + type;
    }
}
