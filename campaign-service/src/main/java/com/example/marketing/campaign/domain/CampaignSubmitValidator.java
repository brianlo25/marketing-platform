package com.example.marketing.campaign.domain;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.model.ValidityType;
import com.example.marketing.campaign.domain.participation.PlayStrategies;
import com.example.marketing.common.error.FieldViolation;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Business validation run on submit (PRD 6.1 rule 6). Returns every violation at once; field paths follow the
 * admin API request (e.g. {@code prizes[0].coupon.faceValue}). Audience existence is checked separately when the
 * reference is locked.
 */
public final class CampaignSubmitValidator {

    public static final int MAX_VALID_DAYS = 365;

    private CampaignSubmitValidator() {
    }

    public static List<FieldViolation> validate(Campaign campaign, Instant now, BigDecimal freeShippingCost) {
        List<FieldViolation> violations = new ArrayList<>();
        if (campaign.getName() == null || campaign.getName().isBlank()) {
            violations.add(new FieldViolation("name", "is required"));
        }
        validateTime(campaign, now, violations);
        validateLimits(campaign, violations);
        validatePrizes(campaign, now, violations);
        validateBudget(campaign, freeShippingCost, violations);
        return violations;
    }

    private static void validateTime(Campaign campaign, Instant now, List<FieldViolation> violations) {
        if (campaign.getStartAt() == null) {
            violations.add(new FieldViolation("startAt", "is required"));
        }
        if (campaign.getEndAt() == null) {
            violations.add(new FieldViolation("endAt", "is required"));
            return;
        }
        if (campaign.getStartAt() != null && !campaign.getStartAt().isBefore(campaign.getEndAt())) {
            violations.add(new FieldViolation("endAt", "must be after startAt"));
        }
        if (!campaign.getEndAt().isAfter(now)) {
            violations.add(new FieldViolation("endAt", "must be in the future"));
        }
    }

    private static void validateLimits(Campaign campaign, List<FieldViolation> violations) {
        Integer total = campaign.getLimitTotal();
        if (total == null || total < 1) {
            violations.add(new FieldViolation("limits.total", "is required and must be at least 1"));
        }
        Integer daily = campaign.getLimitDaily();
        if (daily != null) {
            if (daily < 1) {
                violations.add(new FieldViolation("limits.daily", "must be at least 1"));
            } else if (total != null && daily > total) {
                violations.add(new FieldViolation("limits.daily", "must not exceed limits.total"));
            }
        }
    }

    private static void validatePrizes(Campaign campaign, Instant now, List<FieldViolation> violations) {
        List<Prize> prizes = campaign.getPrizes();
        if (prizes.isEmpty()) {
            violations.add(new FieldViolation("prizes", "at least one prize is required"));
            return;
        }
        // prize count and probabilities depend on the play type (PRD CMP-101)
        violations.addAll(PlayStrategies.of(campaign.getPlayType()).validate(campaign));
        for (int i = 0; i < prizes.size(); i++) {
            Prize prize = prizes.get(i);
            String path = "prizes[" + i + "]";
            if (prize.getName() == null || prize.getName().isBlank()) {
                violations.add(new FieldViolation(path + ".name", "is required"));
            }
            if (prize.getStockTotal() == null || prize.getStockTotal() < 1) {
                violations.add(new FieldViolation(path + ".stockTotal", "is required and must be at least 1"));
            }
            validateCoupon(prize, path + ".coupon", violations);
            validateValidity(prize, now, path + ".coupon.validity", violations);
        }
    }

    private static void validateCoupon(Prize prize, String path, List<FieldViolation> violations) {
        if (prize.getCouponType() == null) {
            violations.add(new FieldViolation(path + ".type", "is required"));
            return;
        }
        switch (prize.getCouponType()) {
            case FIXED_AMOUNT -> {
                if (!isPositive(prize.getFaceValue())) {
                    violations.add(new FieldViolation(path + ".faceValue", "is required for FIXED_AMOUNT"));
                }
            }
            case PERCENTAGE -> {
                BigDecimal percent = prize.getDiscountPercent();
                if (!isPositive(percent) || percent.compareTo(BigDecimal.valueOf(100)) >= 0) {
                    violations.add(new FieldViolation(path + ".discountPercent",
                            "is required for PERCENTAGE and must be between 0 and 100 (exclusive)"));
                }
                if (!isPositive(prize.getMaxDiscount())) {
                    violations.add(new FieldViolation(path + ".maxDiscount", "is required for PERCENTAGE"));
                }
            }
            case FREE_SHIPPING -> {
                // cost comes from the free_shipping_cost setting
            }
        }
        if (prize.getMinSpend() != null && prize.getMinSpend().signum() < 0) {
            violations.add(new FieldViolation(path + ".minSpend", "must not be negative"));
        }
    }

    private static void validateValidity(Prize prize, Instant now, String path, List<FieldViolation> violations) {
        ValidityType type = prize.getValidType();
        if (type == null) {
            violations.add(new FieldViolation(path + ".type", "is required"));
            return;
        }
        if (type == ValidityType.FIXED) {
            if (prize.getValidFrom() == null || prize.getValidTo() == null) {
                violations.add(new FieldViolation(path, "from and to are required for FIXED"));
            } else if (!prize.getValidFrom().isBefore(prize.getValidTo())) {
                violations.add(new FieldViolation(path + ".to", "must be after from"));
            } else if (!prize.getValidTo().isAfter(now)) {
                violations.add(new FieldViolation(path + ".to", "must be in the future"));
            }
        } else {
            Integer days = prize.getValidDays();
            if (days == null || days < 1 || days > MAX_VALID_DAYS) {
                violations.add(new FieldViolation(path + ".days",
                        "is required for RELATIVE and must be between 1 and " + MAX_VALID_DAYS));
            }
        }
    }

    private static void validateBudget(Campaign campaign, BigDecimal freeShippingCost,
                                       List<FieldViolation> violations) {
        BigDecimal budget = campaign.getBudgetAmount();
        if (budget == null) {
            return;
        }
        if (!isPositive(budget)) {
            violations.add(new FieldViolation("budgetAmount", "must be greater than 0"));
            return;
        }
        campaign.getPrizes().stream()
                .map(prize -> UnitCostPolicy.unitCost(prize, freeShippingCost))
                .filter(Objects::nonNull)
                .min(BigDecimal::compareTo)
                .filter(minCost -> budget.compareTo(minCost) < 0)
                .ifPresent(minCost -> violations.add(new FieldViolation("budgetAmount",
                        "must be at least the lowest prize cost " + minCost.toPlainString())));
    }

    private static boolean isPositive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }
}
