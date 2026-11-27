package com.example.marketing.campaign.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/**
 * A prize of a campaign: a coupon specification plus stock (and probability for lotteries).
 */
@Getter
@Builder(toBuilder = true)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Prize {

    private Long id;
    private Long campaignId;
    private String name;
    private int sortNo;
    /** Basis points (1/10000); lotteries only. */
    private Integer probabilityBp;
    private Integer stockTotal;
    /** DB issued count written back by reconciliation; not real-time. */
    private int issuedCount;
    private CouponType couponType;
    private BigDecimal faceValue;
    private BigDecimal discountPercent;
    private BigDecimal minSpend;
    private BigDecimal maxDiscount;
    /** Budget cost of one issued coupon (PRD 6.4.4); fixed on submit. */
    private BigDecimal unitCost;
    private ValidityType validType;
    private Instant validFrom;
    private Instant validTo;
    private Integer validDays;

    static Prize fromDraft(long id, long campaignId, int sortNo, PrizeDraft draft) {
        return Prize.builder()
                .id(id)
                .campaignId(campaignId)
                .name(draft.name())
                .sortNo(sortNo)
                .probabilityBp(draft.probabilityBp())
                .stockTotal(draft.stockTotal())
                .couponType(draft.couponType())
                .faceValue(draft.faceValue())
                .discountPercent(draft.discountPercent())
                .minSpend(draft.minSpend() == null ? BigDecimal.ZERO : draft.minSpend())
                .maxDiscount(draft.maxDiscount())
                .validType(draft.validType())
                .validFrom(draft.validFrom())
                .validTo(draft.validTo())
                .validDays(draft.validDays())
                .build();
    }

    void fixUnitCost(BigDecimal cost) {
        this.unitCost = cost;
    }
}
