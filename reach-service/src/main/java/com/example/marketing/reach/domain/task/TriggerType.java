package com.example.marketing.reach.domain.task;

/**
 * Event-task triggers (PRD RCH-015, RCH-016, 6.16).
 */
public enum TriggerType {
    /** CART_ADD without ORDER_PAID within N minutes (10–1,440, default 30). */
    CART_ABANDONED,
    /** {@code MKT_COUPON_EXPIRING}, optionally only for one campaign. */
    COUPON_EXPIRING,
    /** USER_REGISTERED: welcome message (P1). */
    USER_REGISTERED
}
