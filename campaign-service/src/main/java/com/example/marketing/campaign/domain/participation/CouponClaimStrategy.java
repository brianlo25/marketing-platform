package com.example.marketing.campaign.domain.participation;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.participation.CampaignSnapshot.PrizeMeta;
import com.example.marketing.common.error.FieldViolation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.IntUnaryOperator;

/**
 * {@code COUPON_CLAIM} (PRD CMP-102): exactly one prize; every successful participation gets it.
 */
public class CouponClaimStrategy implements PlayStrategy {

    @Override
    public PlayType type() {
        return PlayType.COUPON_CLAIM;
    }

    @Override
    public List<FieldViolation> validate(Campaign campaign) {
        List<FieldViolation> violations = new ArrayList<>();
        List<Prize> prizes = campaign.getPrizes();
        if (prizes.size() > 1) {
            violations.add(new FieldViolation("prizes", "COUPON_CLAIM requires exactly one prize"));
        }
        for (int i = 0; i < prizes.size(); i++) {
            if (prizes.get(i).getProbabilityBp() != null) {
                violations.add(new FieldViolation("prizes[" + i + "].probabilityBp",
                        "must be empty for COUPON_CLAIM"));
            }
        }
        return violations;
    }

    @Override
    public Optional<PrizeMeta> draw(CampaignSnapshot campaign, IntUnaryOperator random) {
        return campaign.prizes().stream().findFirst();
    }
}
