package com.example.marketing.campaign.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.campaign.domain.model.CampaignAction;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.common.error.BizException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Covers every (status, action) pair against PRD 6.1.
 */
class CampaignStateMachineTest {

    private static final Map<CampaignStatus, Map<CampaignAction, CampaignStatus>> ALLOWED = Map.of(
            CampaignStatus.DRAFT, Map.of(CampaignAction.SUBMIT, CampaignStatus.PENDING_REVIEW),
            CampaignStatus.PENDING_REVIEW, Map.of(
                    CampaignAction.APPROVE, CampaignStatus.PUBLISHED,
                    CampaignAction.REJECT, CampaignStatus.DRAFT,
                    CampaignAction.WITHDRAW, CampaignStatus.DRAFT),
            CampaignStatus.PUBLISHED, Map.of(
                    CampaignAction.START, CampaignStatus.RUNNING,
                    CampaignAction.OFFLINE, CampaignStatus.OFFLINE),
            CampaignStatus.RUNNING, Map.of(
                    CampaignAction.END, CampaignStatus.ENDED,
                    CampaignAction.OFFLINE, CampaignStatus.OFFLINE),
            CampaignStatus.ENDED, Map.of(),
            CampaignStatus.OFFLINE, Map.of());

    static Stream<Arguments> allPairs() {
        List<Arguments> pairs = new ArrayList<>();
        for (CampaignStatus status : CampaignStatus.values()) {
            for (CampaignAction action : CampaignAction.values()) {
                pairs.add(Arguments.of(status, action, ALLOWED.get(status).get(action)));
            }
        }
        return pairs.stream();
    }

    @ParameterizedTest(name = "{0} --{1}--> {2}")
    @MethodSource("allPairs")
    void everyTransitionMatchesThePrd(CampaignStatus from, CampaignAction action, CampaignStatus expected) {
        if (expected == null) {
            assertThat(CampaignStateMachine.target(from, action)).isEmpty();
            assertThatThrownBy(() -> CampaignStateMachine.next(from, action))
                    .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.getErrorCode())
                            .isEqualTo(CampaignErrorCode.CAMPAIGN_STATUS_INVALID));
        } else {
            assertThat(CampaignStateMachine.next(from, action)).isEqualTo(expected);
        }
    }

    @Test
    void terminalStatusesAcceptNothing() {
        for (CampaignStatus status : CampaignStatus.values()) {
            boolean anyAllowed = Stream.of(CampaignAction.values())
                    .anyMatch(action -> CampaignStateMachine.target(status, action).isPresent());
            assertThat(anyAllowed).as(status.name()).isEqualTo(!status.isTerminal());
        }
    }
}
