package com.example.marketing.api.mq;

/**
 * RocketMQ consumer groups (docs/design/04-mq.md section 3). Naming: {@code GID_<SERVICE>_<PURPOSE>};
 * each group subscribes to exactly one topic.
 */
public final class ConsumerGroups {

    public static final String CAMPAIGN_PERSIST = "GID_CAMPAIGN_PERSIST";
    public static final String CAMPAIGN_REWARD = "GID_CAMPAIGN_REWARD";
    public static final String CAMPAIGN_REDEEM = "GID_CAMPAIGN_REDEEM";

    public static final String AUDIENCE_USER_EVENT = "GID_AUDIENCE_USER_EVENT";
    public static final String AUDIENCE_PARTICIPATION = "GID_AUDIENCE_PARTICIPATION";
    public static final String AUDIENCE_ES_SYNC = "GID_AUDIENCE_ES_SYNC";

    public static final String REACH_USER_EVENT = "GID_REACH_USER_EVENT";
    public static final String REACH_PARTICIPATION = "GID_REACH_PARTICIPATION";
    public static final String REACH_CAMPAIGN_STATUS = "GID_REACH_CAMPAIGN_STATUS";
    public static final String REACH_COUPON_EXPIRING = "GID_REACH_COUPON_EXPIRING";
    public static final String REACH_DISPATCH = "GID_REACH_DISPATCH";
    public static final String REACH_DELAYED = "GID_REACH_DELAYED";
    public static final String REACH_RECEIPT = "GID_REACH_RECEIPT";
    public static final String REACH_ES_SYNC = "GID_REACH_ES_SYNC";

    private ConsumerGroups() {
    }
}
