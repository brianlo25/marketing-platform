package com.example.marketing.campaign.domain.participation;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.participation.CampaignSnapshot.PrizeMeta;
import com.example.marketing.common.error.FieldViolation;
import java.util.List;
import java.util.Optional;
import java.util.function.IntUnaryOperator;

/**
 * A play type (PRD CMP-101): its configuration rules and how a participation picks a prize. New play types are
 * new implementations registered in {@link PlayStrategies}; the participation flow does not change.
 */
public interface PlayStrategy {

    PlayType type();

    /**
     * Play-specific submit validation (prize count, probabilities).
     */
    List<FieldViolation> validate(Campaign campaign);

    /**
     * Picks the candidate prize before the atomic deduction; empty means MISS.
     *
     * @param random returns a uniformly distributed int in {@code [0, bound)}
     */
    Optional<PrizeMeta> draw(CampaignSnapshot campaign, IntUnaryOperator random);
}
