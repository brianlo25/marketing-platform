package com.example.marketing.campaign.domain.participation;

import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.model.ValidityType;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Validity of an issued coupon (PRD 6.6 rule 2): a fixed period, or N days counting the issue day, until
 * 23:59:59.999 of the N-th day in Asia/Taipei.
 */
public final class CouponValidityPolicy {

    private CouponValidityPolicy() {
    }

    public static Validity of(Prize prize, Instant issuedAt, ZoneId businessZone) {
        if (prize.getValidType() == ValidityType.FIXED) {
            return new Validity(prize.getValidFrom(), prize.getValidTo());
        }
        LocalDate issueDay = issuedAt.atZone(businessZone).toLocalDate();
        Instant end = issueDay.plusDays(prize.getValidDays()).atStartOfDay(businessZone).toInstant().minusMillis(1);
        return new Validity(issuedAt, end);
    }

    public record Validity(Instant from, Instant to) {
    }
}
