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
}
