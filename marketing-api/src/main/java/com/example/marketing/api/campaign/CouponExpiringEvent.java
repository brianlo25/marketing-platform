package com.example.marketing.api.campaign;

import java.time.Instant;

/**
 * {@code MKT_COUPON_EXPIRING} (docs/design/04-mq.md section 4.2): an AVAILABLE coupon ends within 24 hours. One
 * event per coupon, through the outbox. Keys: {@code userCouponId}.
 */
public record CouponExpiringEvent(Long userCouponId, Long userId, Long campaignId, String couponName,
                                  String couponType, Instant expireAt) {

    public static final String TAG = "EXPIRING";
    public static final String EVENT_TYPE = "COUPON_EXPIRING";
}
