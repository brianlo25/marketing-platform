package com.example.marketing.campaign.domain.participation;

import com.example.marketing.campaign.domain.model.PlayType;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Registry of play strategies by type.
 */
public final class PlayStrategies {

    private static final Map<PlayType, PlayStrategy> STRATEGIES = new EnumMap<>(PlayType.class);

    static {
        for (PlayStrategy strategy : List.of(new CouponClaimStrategy(), new LotteryStrategy())) {
            STRATEGIES.put(strategy.type(), strategy);
        }
    }

    private PlayStrategies() {
    }

    public static PlayStrategy of(PlayType type) {
        PlayStrategy strategy = STRATEGIES.get(type);
        if (strategy == null) {
            throw new IllegalArgumentException("No strategy for play type " + type);
        }
        return strategy;
    }
}
