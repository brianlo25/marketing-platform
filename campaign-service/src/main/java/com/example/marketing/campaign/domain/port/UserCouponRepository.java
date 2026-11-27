package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.participation.UserCoupon;
import java.time.Instant;
import java.util.List;

/**
 * Persistence of user coupons (docs/design/02-erd.md section 1.5).
 */
public interface UserCouponRepository {

    /**
     * @return {@code false} when the participation already has its coupon ({@code uk_participation_prize})
     */
    boolean insert(UserCoupon coupon);

    /**
     * App wallet, newest first, ids below {@code beforeId}.
     *
     * @param status {@code AVAILABLE} returns only coupons still valid at {@code now}; {@code EXPIRED} also
     *               includes AVAILABLE coupons already past their end
     */
    List<UserCoupon> findByUser(long userId, String status, Instant now, Long beforeId, int limit);

    List<UserCoupon> search(Long userId, Long campaignId, String status, int offset, int limit);

    int count(Long userId, Long campaignId, String status);

    /**
     * AVAILABLE → EXPIRED for coupons past their end (PRD 6.6 rule 3).
     *
     * @return rows updated in this batch
     */
    int expire(Instant now, int limit);

    /** AVAILABLE coupons ending in {@code (now, until]} without an expiring notice yet (PRD 6.6 rule 4). */
    List<UserCoupon> findExpiring(Instant now, Instant until, int limit);

    /** Marks the expiring notice sent; {@code false} if another run already did. */
    boolean markExpiringNotified(long id, Instant now);

    List<UserCoupon> findByIds(java.util.Collection<Long> ids);

    /**
     * AVAILABLE → USED for the order.
     *
     * @return rows changed (fewer than requested when a coupon was used meanwhile)
     */
    int markUsed(java.util.Collection<Long> ids, long orderId, Instant at);

    /** Coupons per prize and status of a campaign: {@code prizeId → status → count}. */
    java.util.Map<Long, java.util.Map<String, Long>> countByPrizeAndStatus(long campaignId);
}
