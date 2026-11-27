package com.example.marketing.api.campaign;

/**
 * Payload of {@code MKT_REWARD_GRANT} (outbox). The coupon spec is read from the DB by the consumer.
 */
public record RewardGrantEvent(Long participationId, Long campaignId, Long userId, Long prizeId) {

    public static final String EVENT_TYPE = "REWARD_GRANT";
    public static final String TAG_COUPON = "COUPON";
}
