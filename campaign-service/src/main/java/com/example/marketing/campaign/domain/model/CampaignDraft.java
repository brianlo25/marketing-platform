package com.example.marketing.campaign.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Editable campaign content (create and full-replacement update). Only {@code name} and {@code playType} are
 * required while drafting; the rest is checked on submit (PRD 6.1 rule 6, US-01).
 */
public record CampaignDraft(String name, String description, PlayType playType, Instant startAt, Instant endAt,
                            BigDecimal budgetAmount, MemberLevel minMemberLevel, boolean newCustomerOnly,
                            Long audienceId, Integer limitTotal, Integer limitDaily, String mutexGroup,
                            List<PrizeDraft> prizes) {

    public CampaignDraft {
        prizes = prizes == null ? List.of() : List.copyOf(prizes);
    }
}
