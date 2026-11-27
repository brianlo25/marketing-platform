package com.example.marketing.api.mq;

/**
 * RocketMQ topic names (docs/design/04-mq.md section 2). Naming: {@code MKT_<DOMAIN>_<EVENT>}.
 */
public final class MqTopics {

    /** Behaviour and profile events from the member system (mock-service). NORMAL. */
    public static final String USER_EVENT = "MKT_USER_EVENT";
    /** Successful participation (WIN / MISS). TRANSACTION, see ADR-0002. */
    public static final String CAMPAIGN_PARTICIPATED = "MKT_CAMPAIGN_PARTICIPATED";
    /** Coupon grant after the participation is persisted. NORMAL, via outbox. */
    public static final String REWARD_GRANT = "MKT_REWARD_GRANT";
    /** Campaign status transitions. NORMAL, via outbox. */
    public static final String CAMPAIGN_STATUS_CHANGED = "MKT_CAMPAIGN_STATUS_CHANGED";
    /** Coupon expires within 24 hours. NORMAL, via outbox. */
    public static final String COUPON_EXPIRING = "MKT_COUPON_EXPIRING";
    /** Coupon redeemed by an order. NORMAL, via outbox. */
    public static final String COUPON_REDEEMED = "MKT_COUPON_REDEEMED";
    /** Reach shards and single-user sends. NORMAL, via outbox. */
    public static final String REACH_DISPATCH = "MKT_REACH_DISPATCH";
    /** Quiet-hour deferral, send retry, cart check. DELAY (timer messages), see ADR-0003. */
    public static final String REACH_DELAYED = "MKT_REACH_DELAYED";
    /** Delivery / open / click receipts. NORMAL. */
    public static final String REACH_RECEIPT = "MKT_REACH_RECEIPT";
    /** Users whose audience data changed; refreshes {@code mkt_user_profile}. NORMAL, via outbox (ADR-0008). */
    public static final String AUDIENCE_PROFILE_CHANGED = "MKT_AUDIENCE_PROFILE_CHANGED";
    /** Reach messages whose state changed; refreshes {@code mkt_reach_record}. NORMAL, via outbox (ADR-0008). */
    public static final String REACH_RECORD_CHANGED = "MKT_REACH_RECORD_CHANGED";

    private MqTopics() {
    }
}
