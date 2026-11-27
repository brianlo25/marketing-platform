package com.example.marketing.api.campaign;

import java.time.Instant;

/**
 * {@code MKT_COUPON_REDEEMED} (docs/design/04-mq.md section 4.2): a coupon was used by a paid order. No
 * subscriber in this release. Keys: {@code userCouponId}.
 */
public record CouponRedeemedEvent(Long userCouponId, Long userId, Long campaignId, Long orderId,
                                  Instant redeemedAt) {

    public static final String TAG = "REDEEMED";
    public static final String EVENT_TYPE = "COUPON_REDEEMED";
}
