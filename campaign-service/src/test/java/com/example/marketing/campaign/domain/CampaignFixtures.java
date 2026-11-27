package com.example.marketing.campaign.domain;

import com.example.marketing.campaign.domain.model.CampaignDraft;
import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.model.PrizeDraft;
import com.example.marketing.campaign.domain.model.ValidityType;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Valid drafts for domain tests.
 */
public final class CampaignFixtures {

    public static final Instant NOW = Instant.parse("2026-11-10T02:00:00Z");

    private CampaignFixtures() {
    }

    public static LongSupplier ids() {
        AtomicLong next = new AtomicLong(1000);
        return next::incrementAndGet;
    }

    public static PrizeDraft fixedAmountPrize(int stock) {
        return new PrizeDraft("100 off", null, stock, CouponType.FIXED_AMOUNT, new BigDecimal("100.00"), null,
                new BigDecimal("500.00"), null, ValidityType.RELATIVE, null, null, 7);
    }

    public static PrizeDraft lotteryPrize(String name, int probabilityBp, CouponType type) {
        BigDecimal face = type == CouponType.FIXED_AMOUNT ? new BigDecimal("50.00") : null;
        BigDecimal percent = type == CouponType.PERCENTAGE ? new BigDecimal("15.00") : null;
        BigDecimal maxDiscount = type == CouponType.PERCENTAGE ? new BigDecimal("200.00") : null;
        return new PrizeDraft(name, probabilityBp, 10, type, face, percent, BigDecimal.ZERO, maxDiscount,
                ValidityType.RELATIVE, null, null, 30);
    }

    public static CampaignDraft couponClaim() {
        return new CampaignDraft("Double 11 coupon", "new customers", PlayType.COUPON_CLAIM,
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(2)), new BigDecimal("10000.00"), null, true,
                null, 1, null, null, List.of(fixedAmountPrize(100)));
    }

    public static CampaignDraft lottery(List<PrizeDraft> prizes) {
        return new CampaignDraft("Lucky draw", null, PlayType.LOTTERY, NOW.plus(Duration.ofDays(1)),
                NOW.plus(Duration.ofDays(2)), null, null, false, null, 10, 3, null, prizes);
    }
}
