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
 * {@code LOTTERY} (PRD CMP-103, 6.5): 1-10 prizes with probabilities in basis points (sum ≤ 10000); the rest is
 * MISS. The random number comes from the server. A drawn prize without stock or budget becomes a MISS inside the
 * atomic deduction, without drawing again.
 */
public class LotteryStrategy implements PlayStrategy {

    public static final int MAX_PRIZES = 10;
    public static final int TOTAL_BP = 10_000;

    @Override
    public PlayType type() {
        return PlayType.LOTTERY;
    }

    @Override
    public List<FieldViolation> validate(Campaign campaign) {
        List<FieldViolation> violations = new ArrayList<>();
        List<Prize> prizes = campaign.getPrizes();
        if (prizes.size() > MAX_PRIZES) {
            violations.add(new FieldViolation("prizes", "LOTTERY allows at most " + MAX_PRIZES + " prizes"));
        }
        int sum = 0;
        for (int i = 0; i < prizes.size(); i++) {
            Integer bp = prizes.get(i).getProbabilityBp();
            if (bp == null || bp < 1 || bp > TOTAL_BP) {
                violations.add(new FieldViolation("prizes[" + i + "].probabilityBp",
                        "is required for LOTTERY and must be between 1 and " + TOTAL_BP));
            } else {
                sum += bp;
            }
        }
        if (sum > TOTAL_BP) {
            violations.add(new FieldViolation("prizes", "sum of probabilityBp must not exceed " + TOTAL_BP));
        }
        return violations;
    }

    @Override
    public Optional<PrizeMeta> draw(CampaignSnapshot campaign, IntUnaryOperator random) {
        int roll = random.applyAsInt(TOTAL_BP);
        int cumulative = 0;
        for (PrizeMeta prize : campaign.prizes()) {
            cumulative += prize.probabilityBp();
            if (roll < cumulative) {
                return Optional.of(prize);
            }
        }
        return Optional.empty();
    }
}
