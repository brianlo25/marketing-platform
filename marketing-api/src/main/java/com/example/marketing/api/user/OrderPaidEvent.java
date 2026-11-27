package com.example.marketing.api.user;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Payload of {@code ORDER_PAID} on {@code MKT_USER_EVENT} (docs/design/04-mq.md section 4.2).
 *
 * @param couponIds user coupon ids used by the order (redemption, M5)
 */
public record OrderPaidEvent(Long userId, Long orderId, BigDecimal amount, List<Long> couponIds, Instant paidAt) {
}
