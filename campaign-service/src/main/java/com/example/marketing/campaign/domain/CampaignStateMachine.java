package com.example.marketing.campaign.domain;

import com.example.marketing.campaign.domain.model.CampaignAction;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.common.error.BizException;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * The campaign state machine (PRD 6.1). Every legal transition is listed here; anything else is rejected with
 * {@code CAMPAIGN_STATUS_INVALID}.
 *
 * <pre>
 * DRAFT --SUBMIT--> PENDING_REVIEW --APPROVE--> PUBLISHED --START--> RUNNING --END--> ENDED
 *                   PENDING_REVIEW --REJECT / WITHDRAW--> DRAFT
 *                                                PUBLISHED / RUNNING --OFFLINE--> OFFLINE
 * </pre>
 */
public final class CampaignStateMachine {

    private static final Map<CampaignStatus, Map<CampaignAction, CampaignStatus>> TRANSITIONS =
            new EnumMap<>(CampaignStatus.class);

    static {
        add(CampaignStatus.DRAFT, CampaignAction.SUBMIT, CampaignStatus.PENDING_REVIEW);
        add(CampaignStatus.PENDING_REVIEW, CampaignAction.APPROVE, CampaignStatus.PUBLISHED);
        add(CampaignStatus.PENDING_REVIEW, CampaignAction.REJECT, CampaignStatus.DRAFT);
        add(CampaignStatus.PENDING_REVIEW, CampaignAction.WITHDRAW, CampaignStatus.DRAFT);
        add(CampaignStatus.PUBLISHED, CampaignAction.START, CampaignStatus.RUNNING);
        add(CampaignStatus.PUBLISHED, CampaignAction.OFFLINE, CampaignStatus.OFFLINE);
        add(CampaignStatus.RUNNING, CampaignAction.END, CampaignStatus.ENDED);
        add(CampaignStatus.RUNNING, CampaignAction.OFFLINE, CampaignStatus.OFFLINE);
    }

    private CampaignStateMachine() {
    }

    private static void add(CampaignStatus from, CampaignAction action, CampaignStatus to) {
        TRANSITIONS.computeIfAbsent(from, k -> new EnumMap<>(CampaignAction.class)).put(action, to);
    }

    /**
     * @return the target status, or empty if {@code action} is not allowed in {@code from}
     */
    public static Optional<CampaignStatus> target(CampaignStatus from, CampaignAction action) {
        return Optional.ofNullable(TRANSITIONS.getOrDefault(from, Map.of()).get(action));
    }

    /**
     * @throws BizException {@code CAMPAIGN_STATUS_INVALID} if the transition is not allowed
     */
    public static CampaignStatus next(CampaignStatus from, CampaignAction action) {
        return target(from, action).orElseThrow(() -> new BizException(CampaignErrorCode.CAMPAIGN_STATUS_INVALID,
                "Cannot " + action + " a campaign in status " + from));
    }
}
