package com.example.marketing.campaign.domain.model;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Prize content as entered by the operator. Drafts may be incomplete; completeness is checked on submit.
 */
public record PrizeDraft(String name, Integer probabilityBp, Integer stockTotal, CouponType couponType,
                         BigDecimal faceValue, BigDecimal discountPercent, BigDecimal minSpend,
                         BigDecimal maxDiscount, ValidityType validType, Instant validFrom, Instant validTo,
                         Integer validDays) {
}
