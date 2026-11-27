package com.example.marketing.campaign.domain.model;

import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.CampaignStateMachine;
import com.example.marketing.campaign.domain.UnitCostPolicy;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/**
 * Campaign aggregate: content, prizes and lifecycle (PRD 5.1.1, 6.1). Status changes go through
 * {@link CampaignStateMachine}; each returns the {@link StatusChange} to record and publish.
 */
@Getter
@Builder(toBuilder = true)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Campaign {

    private Long id;
    private String name;
    private String description;
    private PlayType playType;
    private CampaignStatus status;
    private Instant startAt;
    private Instant endAt;
    /** {@code null} means no budget limit. */
    private BigDecimal budgetAmount;
    private MemberLevel minMemberLevel;
    private boolean newCustomerOnly;
    private Long audienceId;
    private AudienceType audienceType;
    private Integer audienceVersion;
    private Long audienceSnapshotId;
    private Integer limitTotal;
    private Integer limitDaily;
    private String mutexGroup;
    private PreheatStatus preheatStatus;
    private Instant preheatedAt;
    private String createdBy;
    private String submittedBy;
    private Instant submittedAt;
    private String reviewedBy;
    private Instant reviewedAt;
    private String rejectReason;
    private String offlineReason;
    private Instant offlineAt;
    private boolean deleted;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
    private List<Prize> prizes;

    /**
     * Creates a new draft.
     *
     * @param prizeIds supplies ids for the prizes
     */
    public static Campaign newDraft(long id, CampaignDraft draft, LongSupplier prizeIds, String createdBy,
                                    Instant now) {
        Campaign campaign = Campaign.builder()
                .id(id)
                .status(CampaignStatus.DRAFT)
                .preheatStatus(PreheatStatus.NONE)
                .createdBy(createdBy)
                .createdAt(now)
                .updatedAt(now)
                .version(0)
                .build();
        campaign.applyDraft(draft, prizeIds, now);
        return campaign;
    }

    /**
     * Replaces the whole content of a draft (PUT semantics). Prizes get new ids.
     */
    public void revise(CampaignDraft draft, LongSupplier prizeIds, Instant now) {
        requireEditable();
        applyDraft(draft, prizeIds, now);
    }

    private void applyDraft(CampaignDraft draft, LongSupplier prizeIds, Instant now) {
        this.name = draft.name();
        this.description = draft.description();
        this.playType = Objects.requireNonNull(draft.playType(), "playType");
        this.startAt = draft.startAt();
        this.endAt = draft.endAt();
        this.budgetAmount = draft.budgetAmount();
        this.minMemberLevel = draft.minMemberLevel();
        this.newCustomerOnly = draft.newCustomerOnly();
        this.audienceId = draft.audienceId();
        this.limitTotal = draft.limitTotal();
        this.limitDaily = draft.limitDaily();
        this.mutexGroup = draft.mutexGroup() == null || draft.mutexGroup().isBlank() ? null : draft.mutexGroup();
        List<Prize> newPrizes = new ArrayList<>();
        for (int i = 0; i < draft.prizes().size(); i++) {
            newPrizes.add(Prize.fromDraft(prizeIds.getAsLong(), id, i + 1, draft.prizes().get(i)));
        }
        this.prizes = List.copyOf(newPrizes);
        this.updatedAt = now;
    }

    /**
     * Soft delete; only drafts can be deleted (PRD CMP-001).
     */
    public void markDeleted(Instant now) {
        requireEditable();
        this.deleted = true;
        this.updatedAt = now;
    }

    /**
     * DRAFT → PENDING_REVIEW. The caller has validated the content and locked the audience (if any).
     * Fixes each prize's budget cost (PRD 6.4.4).
     */
    public StatusChange submit(String operator, AudienceLock audienceLock, BigDecimal freeShippingCost,
                               Instant now) {
        CampaignStatus from = status;
        CampaignStatus to = CampaignStateMachine.next(from, CampaignAction.SUBMIT);
        if (audienceId != null && audienceLock == null) {
            throw new IllegalStateException("Audience must be locked before submit");
        }
        prizes.forEach(prize -> prize.fixUnitCost(UnitCostPolicy.unitCost(prize, freeShippingCost)));
        this.audienceType = audienceLock == null ? null : audienceLock.type();
        this.audienceVersion = audienceLock == null ? null : audienceLock.versionNo();
        this.audienceSnapshotId = audienceLock == null ? null : audienceLock.snapshotId();
        this.submittedBy = operator;
        this.submittedAt = now;
        return transition(from, to, CampaignAction.SUBMIT, OperatorType.ADMIN, operator, null, now);
    }

    /**
     * PENDING_REVIEW → DRAFT by the submitter (PRD CMP-004).
     */
    public StatusChange withdraw(String operator, Instant now) {
        CampaignStatus from = status;
        CampaignStatus to = CampaignStateMachine.next(from, CampaignAction.WITHDRAW);
        if (!Objects.equals(submittedBy, operator)) {
            throw new BizException(CommonErrorCode.FORBIDDEN, "Only the submitter can withdraw the campaign");
        }
        return transition(from, to, CampaignAction.WITHDRAW, OperatorType.ADMIN, operator, null, now);
    }

    /**
     * PENDING_REVIEW → PUBLISHED. The creator cannot approve (PRD CMP-005); the end time must not have passed
     * (PRD 6.1 rule 4).
     */
    public StatusChange approve(String operator, Instant now) {
        CampaignStatus from = status;
        CampaignStatus to = CampaignStateMachine.next(from, CampaignAction.APPROVE);
        if (Objects.equals(createdBy, operator)) {
            throw new BizException(CampaignErrorCode.SELF_REVIEW_FORBIDDEN);
        }
        if (!now.isBefore(endAt)) {
            throw new BizException(CampaignErrorCode.CAMPAIGN_ALREADY_EXPIRED);
        }
        this.reviewedBy = operator;
        this.reviewedAt = now;
        return transition(from, to, CampaignAction.APPROVE, OperatorType.ADMIN, operator, null, now);
    }

    /**
     * PENDING_REVIEW → DRAFT with a mandatory reason (PRD CMP-003). Only approval is forbidden for the creator
     * (CMP-005); a creator who wants the campaign back can also withdraw it.
     */
    public StatusChange reject(String operator, String reason, Instant now) {
        CampaignStatus from = status;
        CampaignStatus to = CampaignStateMachine.next(from, CampaignAction.REJECT);
        String required = requireReason(reason);
        this.reviewedBy = operator;
        this.reviewedAt = now;
        this.rejectReason = required;
        return transition(from, to, CampaignAction.REJECT, OperatorType.ADMIN, operator, required, now);
    }

    /**
     * PUBLISHED / RUNNING → OFFLINE with a mandatory reason (PRD CMP-007).
     */
    public StatusChange offline(String operator, String reason, Instant now) {
        CampaignStatus from = status;
        CampaignStatus to = CampaignStateMachine.next(from, CampaignAction.OFFLINE);
        String required = requireReason(reason);
        this.offlineReason = required;
        this.offlineAt = now;
        return transition(from, to, CampaignAction.OFFLINE, OperatorType.ADMIN, operator, required, now);
    }

    /**
     * Whether the scheduler should start the campaign: published, start time reached, preheat done.
     */
    public boolean isStartDue(Instant now) {
        return status == CampaignStatus.PUBLISHED && !now.isBefore(startAt) && preheatStatus == PreheatStatus.DONE;
    }

    /**
     * PUBLISHED → RUNNING by the scheduler (PRD 6.1).
     */
    public StatusChange start(Instant now) {
        CampaignStatus from = status;
        CampaignStatus to = CampaignStateMachine.next(from, CampaignAction.START);
        if (now.isBefore(startAt)) {
            throw new BizException(CampaignErrorCode.CAMPAIGN_STATUS_INVALID, "Start time not reached");
        }
        if (preheatStatus != PreheatStatus.DONE) {
            throw new BizException(CampaignErrorCode.CAMPAIGN_STATUS_INVALID, "Campaign is not preheated");
        }
        return transition(from, to, CampaignAction.START, OperatorType.SYSTEM, null, null, now);
    }

    public boolean isEndDue(Instant now) {
        return status == CampaignStatus.RUNNING && !now.isBefore(endAt);
    }

    /**
     * RUNNING → ENDED by the scheduler (PRD 6.1).
     */
    public StatusChange end(Instant now) {
        CampaignStatus from = status;
        CampaignStatus to = CampaignStateMachine.next(from, CampaignAction.END);
        if (now.isBefore(endAt)) {
            throw new BizException(CampaignErrorCode.CAMPAIGN_STATUS_INVALID, "End time not reached");
        }
        return transition(from, to, CampaignAction.END, OperatorType.SYSTEM, null, null, now);
    }

    /**
     * Whether participation data should be loaded into Redis: approved and not finished.
     */
    public boolean isPreheatable() {
        return status == CampaignStatus.PUBLISHED || status == CampaignStatus.RUNNING;
    }

    public Prize prize(long prizeId) {
        return prizes.stream().filter(p -> p.getId() == prizeId).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown prize " + prizeId));
    }

    private StatusChange transition(CampaignStatus from, CampaignStatus to, CampaignAction action,
                                    OperatorType operatorType, String operator, String reason, Instant now) {
        this.status = to;
        this.updatedAt = now;
        return new StatusChange(id, from, to, action, operatorType, operator, reason, now);
    }

    private void requireEditable() {
        if (status != CampaignStatus.DRAFT) {
            throw new BizException(CampaignErrorCode.CAMPAIGN_NOT_EDITABLE,
                    "Only DRAFT campaigns can be edited or deleted; current status is " + status);
        }
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "Reason is required");
        }
        return reason.trim();
    }
}
