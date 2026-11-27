package com.example.marketing.campaign.domain.port;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * {@code coupon_redemption}: one row per order ({@code uk_order}), the idempotency key of redemption.
 */
public interface RedemptionRepository {

    /**
     * @return {@code false} if the order was already processed
     */
    boolean insert(long id, long orderId, long userId, BigDecimal orderAmount, List<Long> couponIds, String result,
                   String failReason, Instant at);

    /** {@code SUCCESS} or {@code FAILED} of a processed order, or {@code null}. */
    String resultOf(long orderId);
}
