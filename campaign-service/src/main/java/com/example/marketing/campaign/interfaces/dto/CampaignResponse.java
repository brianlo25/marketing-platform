package com.example.marketing.campaign.interfaces.dto;

import com.example.marketing.campaign.domain.model.AudienceType;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.model.MemberLevel;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import com.example.marketing.campaign.domain.model.ValidityType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Campaign detail for the admin API.
 */
public record CampaignResponse(
        Long id,
        String name,
        String description,
        PlayType playType,
        CampaignStatus status,
        Instant startAt,
        Instant endAt,
        BigDecimal budgetAmount,
        Eligibility eligibility,
        Limits limits,
        String mutexGroup,
        PreheatStatus preheatStatus,
        Instant preheatedAt,
        String createdBy,
        String submittedBy,
        Instant submittedAt,
        String reviewedBy,
        Instant reviewedAt,
        String rejectReason,
        String offlineReason,
        Instant offlineAt,
        Instant createdAt,
        Instant updatedAt,
        int version,
        List<Prize> prizes) {

    /**
     * @param audienceType      locked on submit
     * @param audienceVersion   locked version (DYNAMIC)
     * @param audienceSnapshotId locked snapshot (STATIC)
     */
    public record Eligibility(MemberLevel minMemberLevel, boolean newCustomerOnly, Long audienceId,
                              AudienceType audienceType, Integer audienceVersion, Long audienceSnapshotId) {
    }

    public record Limits(Integer total, Integer daily) {
    }

    /**
     * @param issuedCount       DB issued count written back by reconciliation
     * @param remainingRealtime remaining stock in Redis; {@code null} when not preheated
     * @param unitCost          budget cost per coupon, fixed on submit
     */
    public record Prize(Long id, String name, int sortNo, Integer probabilityBp, Integer stockTotal,
                        int issuedCount, Long remainingRealtime, BigDecimal unitCost, Coupon coupon) {
    }

    public record Coupon(CouponType type, BigDecimal faceValue, BigDecimal discountPercent, BigDecimal minSpend,
                         BigDecimal maxDiscount, Validity validity) {
    }

    public record Validity(ValidityType type, Instant from, Instant to, Integer days) {
    }
}
