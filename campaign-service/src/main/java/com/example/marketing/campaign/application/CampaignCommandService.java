package com.example.marketing.campaign.application;

import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.CampaignStateMachine;
import com.example.marketing.campaign.domain.CampaignSubmitValidator;
import com.example.marketing.campaign.domain.model.AudienceLock;
import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignAction;
import com.example.marketing.campaign.domain.model.CampaignDraft;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import com.example.marketing.campaign.domain.model.StatusChange;
import com.example.marketing.campaign.domain.port.AudienceReferencePort;
import com.example.marketing.campaign.domain.port.CampaignCache;
import com.example.marketing.campaign.domain.port.CampaignEventPublisher;
import com.example.marketing.campaign.domain.port.CampaignRepository;
import com.example.marketing.campaign.domain.port.CampaignSettings;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.error.FieldViolation;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.security.AdminPrincipal;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Admin write operations on campaigns (PRD CMP-001, 003-005, 007-009).
 *
 * <p>Transaction boundaries are explicit ({@link TransactionTemplate}): remote calls (audience lock) happen before
 * the transaction, Redis work (preheat, status sync) after it commits. Inside the transaction the campaign row,
 * status log, outbox event and audit log are written together (ADR-0001).
 */
@Service
public class CampaignCommandService {

    static final String RESOURCE_TYPE = "CAMPAIGN";
    private static final Logger log = LoggerFactory.getLogger(CampaignCommandService.class);

    /** Status an action leads to; a repeated call that finds the campaign there is answered idempotently. */
    private static final Map<CampaignAction, CampaignStatus> ADMIN_ACTION_TARGET = new EnumMap<>(Map.of(
            CampaignAction.SUBMIT, CampaignStatus.PENDING_REVIEW,
            CampaignAction.WITHDRAW, CampaignStatus.DRAFT,
            CampaignAction.APPROVE, CampaignStatus.PUBLISHED,
            CampaignAction.REJECT, CampaignStatus.DRAFT,
            CampaignAction.OFFLINE, CampaignStatus.OFFLINE));

    private final CampaignRepository repository;
    private final CampaignCache cache;
    private final CampaignEventPublisher eventPublisher;
    private final AudienceReferencePort audienceReferences;
    private final CampaignSettings settings;
    private final CampaignPreheater preheater;
    private final AuditLogWriter auditLog;
    private final IdGenerator idGenerator;
    private final TransactionTemplate tx;
    private final Clock clock;

    public CampaignCommandService(CampaignRepository repository, CampaignCache cache,
                                  CampaignEventPublisher eventPublisher, AudienceReferencePort audienceReferences,
                                  CampaignSettings settings, CampaignPreheater preheater, AuditLogWriter auditLog,
                                  IdGenerator idGenerator, TransactionTemplate tx, Clock clock) {
        this.repository = repository;
        this.cache = cache;
        this.eventPublisher = eventPublisher;
        this.audienceReferences = audienceReferences;
        this.settings = settings;
        this.preheater = preheater;
        this.auditLog = auditLog;
        this.idGenerator = idGenerator;
        this.tx = tx;
        this.clock = clock;
    }

    public Campaign create(AdminPrincipal admin, CampaignDraft draft) {
        Campaign campaign = Campaign.newDraft(idGenerator.nextId(), draft, idGenerator::nextId, admin.adminId(),
                now());
        tx.executeWithoutResult(status -> {
            repository.insert(campaign);
            auditLog.write(admin, "CAMPAIGN_CREATE", RESOURCE_TYPE, campaign.getId().toString(),
                    detail("name", campaign.getName(), "playType", campaign.getPlayType()));
        });
        return load(campaign.getId());
    }

    public Campaign update(AdminPrincipal admin, long id, CampaignDraft draft, int expectedVersion) {
        Campaign campaign = load(id);
        requireVersion(campaign, expectedVersion);
        campaign.revise(draft, idGenerator::nextId, now());
        tx.executeWithoutResult(status -> {
            if (!repository.updateDraft(campaign, expectedVersion)) {
                throw conflict(id);
            }
            auditLog.write(admin, "CAMPAIGN_UPDATE", RESOURCE_TYPE, Long.toString(id),
                    detail("name", campaign.getName(), "fromVersion", expectedVersion));
        });
        return load(id);
    }

    public void delete(AdminPrincipal admin, long id) {
        Campaign campaign = load(id);
        int expectedVersion = campaign.getVersion();
        campaign.markDeleted(now());
        tx.executeWithoutResult(status -> {
            if (!repository.markDeleted(campaign, expectedVersion)) {
                throw conflict(id);
            }
            auditLog.write(admin, "CAMPAIGN_DELETE", RESOURCE_TYPE, Long.toString(id),
                    detail("name", campaign.getName()));
        });
        // a draft that was submitted and sent back still holds its reference; release is idempotent
        if (campaign.getAudienceId() != null) {
            try {
                audienceReferences.release(campaign.getAudienceId(), id);
            } catch (RuntimeException e) {
                log.warn("Cannot release audience {} of deleted campaign {}", campaign.getAudienceId(), id, e);
            }
        }
    }

    /**
     * DRAFT → PENDING_REVIEW after business validation and locking the referenced audience (PRD 6.1).
     */
    public Campaign submit(AdminPrincipal admin, long id) {
        Campaign campaign = load(id);
        Optional<Campaign> repeated = idempotentRepeat(campaign, CampaignAction.SUBMIT);
        if (repeated.isPresent()) {
            return repeated.get();
        }
        CampaignStateMachine.next(campaign.getStatus(), CampaignAction.SUBMIT);
        Instant now = now();
        BigDecimal freeShippingCost = settings.freeShippingCost();
        List<FieldViolation> violations = CampaignSubmitValidator.validate(campaign, now, freeShippingCost);
        if (!violations.isEmpty()) {
            throw new BizException(CampaignErrorCode.CAMPAIGN_VALIDATION_FAILED,
                    "Campaign has " + violations.size() + " validation error(s)", violations);
        }
        // remote call before the transaction (CLAUDE.md section 7)
        AudienceLock lock = campaign.getAudienceId() == null ? null
                : audienceReferences.lock(campaign.getAudienceId(), id);
        return applyTransition(admin, campaign, c -> c.submit(admin.adminId(), lock, freeShippingCost, now));
    }

    public Campaign withdraw(AdminPrincipal admin, long id) {
        return adminTransition(admin, id, CampaignAction.WITHDRAW, c -> c.withdraw(admin.adminId(), now()));
    }

    /**
     * PENDING_REVIEW → PUBLISHED, then preheat right after commit. A failed preheat does not fail the approval;
     * the lifecycle job retries it.
     */
    public Campaign approve(AdminPrincipal admin, long id) {
        Campaign approved = adminTransition(admin, id, CampaignAction.APPROVE,
                c -> c.approve(admin.adminId(), now()));
        if (approved.getPreheatStatus() != PreheatStatus.DONE) {
            preheater.preheat(approved);
            return load(id);
        }
        return approved;
    }

    public Campaign reject(AdminPrincipal admin, long id, String reason) {
        return adminTransition(admin, id, CampaignAction.REJECT, c -> c.reject(admin.adminId(), reason, now()));
    }

    /**
     * PUBLISHED / RUNNING → OFFLINE. Redis {@code meta.status} is updated right after commit so participation
     * stops immediately (US-05); the lifecycle job re-syncs it if this update fails.
     */
    public Campaign offline(AdminPrincipal admin, long id, String reason) {
        Campaign offline = adminTransition(admin, id, CampaignAction.OFFLINE,
                c -> c.offline(admin.adminId(), reason, now()));
        syncCacheStatus(offline);
        releaseAudience(offline);
        return offline;
    }

    /**
     * Manual re-preheat (ADMIN) for PUBLISHED / RUNNING campaigns.
     */
    public Campaign preheat(AdminPrincipal admin, long id) {
        Campaign campaign = load(id);
        if (!campaign.isPreheatable()) {
            throw new BizException(CampaignErrorCode.CAMPAIGN_STATUS_INVALID,
                    "Only PUBLISHED or RUNNING campaigns can be preheated; current status is "
                            + campaign.getStatus());
        }
        boolean done = preheater.preheat(campaign);
        tx.executeWithoutResult(status -> auditLog.write(admin, "CAMPAIGN_PREHEAT", RESOURCE_TYPE,
                Long.toString(id), detail("success", done)));
        if (!done) {
            throw new BizException(CampaignErrorCode.PREHEAT_FAILED);
        }
        return load(id);
    }

    private Campaign adminTransition(AdminPrincipal admin, long id, CampaignAction action,
                                     Function<Campaign, StatusChange> operation) {
        Campaign campaign = load(id);
        Optional<Campaign> repeated = idempotentRepeat(campaign, action);
        if (repeated.isPresent()) {
            return repeated.get();
        }
        return applyTransition(admin, campaign, operation);
    }

    private Campaign applyTransition(AdminPrincipal admin, Campaign campaign,
                                     Function<Campaign, StatusChange> operation) {
        CampaignStatus expectedStatus = campaign.getStatus();
        int expectedVersion = campaign.getVersion();
        StatusChange change = operation.apply(campaign);
        tx.executeWithoutResult(status -> {
            if (!repository.updateLifecycle(campaign, expectedStatus, expectedVersion)) {
                throw conflict(campaign.getId());
            }
            repository.appendStatusLog(idGenerator.nextId(), change);
            eventPublisher.statusChanged(change);
            auditLog.write(admin, "CAMPAIGN_" + change.action(), RESOURCE_TYPE, campaign.getId().toString(),
                    detail("fromStatus", change.from(), "toStatus", change.to(), "reason", change.reason()));
        });
        return load(campaign.getId());
    }

    /**
     * State-changing APIs are naturally idempotent (docs/design/03-api.md section 0.5): if the campaign already
     * is in the action's target status because of that same action, the current state is returned.
     */
    private Optional<Campaign> idempotentRepeat(Campaign campaign, CampaignAction action) {
        if (campaign.getStatus() != ADMIN_ACTION_TARGET.get(action)) {
            return Optional.empty();
        }
        return repository.findLastAction(campaign.getId())
                .filter(last -> last == action)
                .map(last -> campaign);
    }

    private void syncCacheStatus(Campaign campaign) {
        try {
            cache.updateStatus(campaign.getId(), campaign.getStatus());
        } catch (RuntimeException e) {
            log.warn("Cannot sync Redis status of campaign {}; the lifecycle job will retry", campaign.getId(), e);
        }
    }

    private void releaseAudience(Campaign campaign) {
        if (campaign.getAudienceId() == null || !campaign.getStatus().isTerminal()) {
            return;
        }
        try {
            audienceReferences.release(campaign.getAudienceId(), campaign.getId());
        } catch (RuntimeException e) {
            log.warn("Cannot release audience {} of campaign {}", campaign.getAudienceId(), campaign.getId(), e);
        }
    }

    private Campaign load(long id) {
        return repository.findById(id).orElseThrow(() -> new BizException(CampaignErrorCode.CAMPAIGN_NOT_FOUND));
    }

    private static void requireVersion(Campaign campaign, int expectedVersion) {
        if (campaign.getVersion() != expectedVersion) {
            throw conflict(campaign.getId());
        }
    }

    private static BizException conflict(long id) {
        return new BizException(CommonErrorCode.VERSION_CONFLICT,
                "Campaign " + id + " has been modified, please reload");
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    /**
     * Audit detail from alternating key/value pairs; {@code null} values are kept.
     */
    static Map<String, Object> detail(Object... keyValues) {
        Map<String, Object> detail = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            detail.put(keyValues[i].toString(), keyValues[i + 1]);
        }
        return detail;
    }
}
