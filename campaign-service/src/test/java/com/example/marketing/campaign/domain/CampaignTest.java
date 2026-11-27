package com.example.marketing.campaign.domain;

import static com.example.marketing.campaign.domain.CampaignFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.campaign.domain.model.AudienceLock;
import com.example.marketing.campaign.domain.model.AudienceType;
import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignAction;
import com.example.marketing.campaign.domain.model.CampaignDraft;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.OperatorType;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import com.example.marketing.campaign.domain.model.StatusChange;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.error.ErrorCode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

class CampaignTest {

    private static final BigDecimal SHIPPING = new BigDecimal("60.00");

    private Campaign draft() {
        return Campaign.newDraft(1L, CampaignFixtures.couponClaim(), CampaignFixtures.ids(), "op-1", NOW);
    }

    private Campaign submitted() {
        Campaign campaign = draft();
        campaign.submit("op-1", null, SHIPPING, NOW);
        return campaign;
    }

    private Campaign published() {
        Campaign campaign = submitted();
        campaign.approve("approver-1", NOW);
        return campaign;
    }

    private Campaign preheatedPublished() {
        Campaign campaign = published();
        return campaign.toBuilder().preheatStatus(PreheatStatus.DONE).build();
    }

    private static void assertBiz(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test
    void newDraftHasPrizesWithIdsAndDefaults() {
        Campaign campaign = draft();

        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.DRAFT);
        assertThat(campaign.getPreheatStatus()).isEqualTo(PreheatStatus.NONE);
        assertThat(campaign.getCreatedBy()).isEqualTo("op-1");
        assertThat(campaign.getPrizes()).hasSize(1);
        assertThat(campaign.getPrizes().get(0).getId()).isNotNull();
        assertThat(campaign.getPrizes().get(0).getCampaignId()).isEqualTo(1L);
        assertThat(campaign.getPrizes().get(0).getSortNo()).isEqualTo(1);
        assertThat(campaign.getPrizes().get(0).getUnitCost()).isNull();
    }

    @Test
    void missingMinSpendDefaultsToZero() {
        CampaignDraft source = CampaignFixtures.couponClaim();
        var prize = source.prizes().get(0);
        var withoutMinSpend = new com.example.marketing.campaign.domain.model.PrizeDraft(prize.name(), null,
                prize.stockTotal(), prize.couponType(), prize.faceValue(), null, null, null, prize.validType(),
                null, null, prize.validDays());
        Campaign campaign = Campaign.newDraft(1L, new CampaignDraft(source.name(), null, source.playType(),
                source.startAt(), source.endAt(), null, null, false, null, 1, null, null,
                java.util.List.of(withoutMinSpend)), CampaignFixtures.ids(), "op-1", NOW);

        assertThat(campaign.getPrizes().get(0).getMinSpend()).isEqualByComparingTo("0");
    }

    @Test
    void onlyDraftsCanBeRevisedOrDeleted() {
        Campaign campaign = submitted();

        assertBiz(() -> campaign.revise(CampaignFixtures.couponClaim(), CampaignFixtures.ids(), NOW),
                CampaignErrorCode.CAMPAIGN_NOT_EDITABLE);
        assertBiz(() -> campaign.markDeleted(NOW), CampaignErrorCode.CAMPAIGN_NOT_EDITABLE);
    }

    @Test
    void reviseReplacesPrizes() {
        Campaign campaign = draft();
        Long oldPrizeId = campaign.getPrizes().get(0).getId();

        campaign.revise(CampaignFixtures.couponClaim(), () -> 9999L, NOW.plusSeconds(1));

        assertThat(campaign.getPrizes()).extracting(p -> p.getId()).containsExactly(9999L);
        assertThat(oldPrizeId).isNotEqualTo(9999L);
        assertThat(campaign.getUpdatedAt()).isEqualTo(NOW.plusSeconds(1));
    }

    @Test
    void submitFixesUnitCostsAndRecordsSubmitter() {
        Campaign campaign = draft();

        StatusChange change = campaign.submit("op-1", null, SHIPPING, NOW);

        assertThat(change).isEqualTo(new StatusChange(1L, CampaignStatus.DRAFT, CampaignStatus.PENDING_REVIEW,
                CampaignAction.SUBMIT, OperatorType.ADMIN, "op-1", null, NOW));
        assertThat(campaign.getSubmittedBy()).isEqualTo("op-1");
        assertThat(campaign.getPrizes().get(0).getUnitCost()).isEqualByComparingTo("100.00");
    }

    @Test
    void submitStoresTheLockedAudience() {
        CampaignDraft source = CampaignFixtures.couponClaim();
        CampaignDraft withAudience = new CampaignDraft(source.name(), null, source.playType(), source.startAt(),
                source.endAt(), null, null, false, 77L, 1, null, null, source.prizes());
        Campaign campaign = Campaign.newDraft(1L, withAudience, CampaignFixtures.ids(), "op-1", NOW);

        assertThatThrownBy(() -> campaign.submit("op-1", null, SHIPPING, NOW))
                .isInstanceOf(IllegalStateException.class);

        campaign.submit("op-1", new AudienceLock(AudienceType.STATIC, null, 555L), SHIPPING, NOW);
        assertThat(campaign.getAudienceType()).isEqualTo(AudienceType.STATIC);
        assertThat(campaign.getAudienceSnapshotId()).isEqualTo(555L);
        assertThat(campaign.getAudienceVersion()).isNull();
    }

    @Test
    void onlyTheSubmitterCanWithdraw() {
        Campaign campaign = submitted();

        assertBiz(() -> campaign.withdraw("op-2", NOW), CommonErrorCode.FORBIDDEN);

        StatusChange change = campaign.withdraw("op-1", NOW);
        assertThat(change.to()).isEqualTo(CampaignStatus.DRAFT);
        assertThat(change.action()).isEqualTo(CampaignAction.WITHDRAW);
    }

    @Test
    void creatorCannotApprove() {
        Campaign campaign = submitted();

        assertBiz(() -> campaign.approve("op-1", NOW), CampaignErrorCode.SELF_REVIEW_FORBIDDEN);
        assertThat(campaign.getStatus()).isEqualTo(CampaignStatus.PENDING_REVIEW);
    }

    @Test
    void approveFailsAfterEndTime() {
        Campaign campaign = submitted();

        assertBiz(() -> campaign.approve("approver-1", campaign.getEndAt()), CampaignErrorCode.CAMPAIGN_ALREADY_EXPIRED);
    }

    @Test
    void approveRecordsReviewer() {
        Campaign campaign = submitted();

        StatusChange change = campaign.approve("approver-1", NOW);

        assertThat(change.to()).isEqualTo(CampaignStatus.PUBLISHED);
        assertThat(campaign.getReviewedBy()).isEqualTo("approver-1");
        assertThat(campaign.getReviewedAt()).isEqualTo(NOW);
    }

    @Test
    void rejectRequiresReason() {
        Campaign campaign = submitted();

        assertBiz(() -> campaign.reject("approver-1", "  ", NOW), CommonErrorCode.BAD_REQUEST);

        StatusChange change = campaign.reject("approver-1", " wrong dates ", NOW);
        assertThat(change.to()).isEqualTo(CampaignStatus.DRAFT);
        assertThat(change.reason()).isEqualTo("wrong dates");
        assertThat(campaign.getRejectReason()).isEqualTo("wrong dates");
    }

    @Test
    void startRequiresStartTimeAndPreheat() {
        Campaign notPreheated = published();
        Instant start = notPreheated.getStartAt();
        assertThat(notPreheated.isStartDue(start)).isFalse();
        assertBiz(() -> notPreheated.start(start), CampaignErrorCode.CAMPAIGN_STATUS_INVALID);

        Campaign preheated = preheatedPublished();
        assertThat(preheated.isStartDue(start.minusMillis(1))).isFalse();
        assertBiz(() -> preheated.start(start.minusMillis(1)), CampaignErrorCode.CAMPAIGN_STATUS_INVALID);

        assertThat(preheated.isStartDue(start)).isTrue();
        StatusChange change = preheated.start(start);
        assertThat(change.operatorType()).isEqualTo(OperatorType.SYSTEM);
        assertThat(change.to()).isEqualTo(CampaignStatus.RUNNING);
    }

    @Test
    void endRequiresEndTime() {
        Campaign campaign = preheatedPublished();
        campaign.start(campaign.getStartAt());
        Instant end = campaign.getEndAt();

        assertThat(campaign.isEndDue(end.minusMillis(1))).isFalse();
        assertBiz(() -> campaign.end(end.minusMillis(1)), CampaignErrorCode.CAMPAIGN_STATUS_INVALID);

        assertThat(campaign.isEndDue(end)).isTrue();
        assertThat(campaign.end(end).to()).isEqualTo(CampaignStatus.ENDED);
        assertThat(campaign.getStatus().isTerminal()).isTrue();
    }

    @Test
    void offlineFromPublishedOrRunningWithReason() {
        Campaign published = published();
        assertBiz(() -> published.offline("approver-1", null, NOW), CommonErrorCode.BAD_REQUEST);
        assertThat(published.offline("approver-1", "fraud", NOW).to()).isEqualTo(CampaignStatus.OFFLINE);
        assertThat(published.getOfflineReason()).isEqualTo("fraud");
        assertThat(published.getOfflineAt()).isEqualTo(NOW);

        Campaign running = preheatedPublished();
        running.start(running.getStartAt());
        assertThat(running.offline("approver-1", "fraud", NOW).from()).isEqualTo(CampaignStatus.RUNNING);

        assertBiz(() -> draft().offline("approver-1", "fraud", NOW), CampaignErrorCode.CAMPAIGN_STATUS_INVALID);
    }

    @Test
    void terminalCampaignsCannotChange() {
        Campaign campaign = published();
        campaign.offline("approver-1", "fraud", NOW);

        assertBiz(() -> campaign.offline("approver-1", "again", NOW), CampaignErrorCode.CAMPAIGN_STATUS_INVALID);
        assertBiz(() -> campaign.start(NOW.plus(Duration.ofDays(1))), CampaignErrorCode.CAMPAIGN_STATUS_INVALID);
        assertThat(campaign.isPreheatable()).isFalse();
    }
}
