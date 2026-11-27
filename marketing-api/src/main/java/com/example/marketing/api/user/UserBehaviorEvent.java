package com.example.marketing.api.user;

/**
 * Payload of {@code LOGIN}, {@code PAGE_VIEW} and {@code CART_ADD} on {@code MKT_USER_EVENT}
 * (docs/design/04-mq.md section 4.2); fields not used by an event type are {@code null}.
 *
 * @param page       {@code PAGE_VIEW}: page name
 * @param campaignId {@code PAGE_VIEW}: viewed campaign, if any
 * @param skuId      {@code CART_ADD}: added product
 * @param quantity   {@code CART_ADD}: added quantity
 */
public record UserBehaviorEvent(Long userId, String page, Long campaignId, String skuId, Integer quantity) {
}
