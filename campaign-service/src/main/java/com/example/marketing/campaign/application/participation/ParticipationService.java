package com.example.marketing.campaign.application.participation;

import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.participation.BlacklistEntry.BlacklistType;
import com.example.marketing.campaign.domain.participation.CampaignSnapshot;
import com.example.marketing.campaign.domain.participation.CampaignSnapshot.PrizeMeta;
import com.example.marketing.campaign.domain.participation.Deduction;
import com.example.marketing.campaign.domain.participation.JournalEntry;
import com.example.marketing.campaign.domain.participation.ParticipationOutcome;
import com.example.marketing.campaign.domain.participation.ParticipationOutcome.PrizeView;
import com.example.marketing.campaign.domain.participation.ParticipationRequest;
import com.example.marketing.campaign.domain.participation.PlayStrategies;
import com.example.marketing.campaign.domain.port.CampaignSettings;
import com.example.marketing.campaign.domain.port.EligibilityPort;
import com.example.marketing.campaign.domain.port.EligibilityPort.EligibilityUnavailableException;
import com.example.marketing.campaign.domain.port.EligibilityPort.Verdict;
import com.example.marketing.campaign.domain.port.ParticipationCache;
import com.example.marketing.campaign.domain.port.ParticipationCache.MutexClaim;
import com.example.marketing.campaign.domain.port.ParticipationMessagePort;
import com.example.marketing.campaign.domain.port.ParticipationMessagePort.DeductionUncertainException;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.ErrorCode;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.idempotency.IdempotencyKeys;
import com.example.marketing.common.security.UserPrincipal;
import com.example.marketing.common.time.BusinessClock;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * Participation (PRD CMP-301~304, 401, 403, 404; checks in the order of PRD 6.2):
 * idempotency → status/time → blacklist → user rate limit → eligibility (fail closed) → mutex group → cheap
 * pre-checks → draw → transactional message whose local transaction is the atomic Redis deduction (ADR-0002).
 *
 * <p>Final results — WIN, MISS and deterministic rejections — are kept for the {@code Idempotency-Key} for 24
 * hours; transient failures (not active yet, rate limit, dependency or system errors) release the key so the
 * client can retry with it (PRD CMP-404, C7). No DB access on this path.
 */
@Service
public class ParticipationService {

    private static final Logger log = LoggerFactory.getLogger(ParticipationService.class);

    private final ParticipationCache cache;
    private final EligibilityPort eligibility;
    private final ParticipationMessagePort messages;
    private final CampaignSettings settings;
    private final IdGenerator idGenerator;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final MeterRegistry meterRegistry;
    private final SecureRandom random = new SecureRandom();

    public ParticipationService(ParticipationCache cache, EligibilityPort eligibility,
                                ParticipationMessagePort messages, CampaignSettings settings, IdGenerator idGenerator,
                                ObjectMapper objectMapper, Clock clock, MeterRegistry meterRegistry) {
        this.cache = cache;
        this.eligibility = eligibility;
        this.messages = messages;
        this.settings = settings;
        this.idGenerator = idGenerator;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.meterRegistry = meterRegistry;
    }

    public ParticipationOutcome participate(UserPrincipal user, long campaignId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BizException(CampaignErrorCode.IDEMPOTENCY_KEY_REQUIRED);
        }
        IdempotencyKeys.requireValid(idempotencyKey);
        Timer.Sample sample = Timer.start(meterRegistry);
        String resultTag = "ERROR";
        String playType = "UNKNOWN";
        try {
            Optional<String> stored = claim(user.userId(), idempotencyKey);
            if (stored.isPresent()) {
                return replay(stored.get());
            }
            Attempt attempt = new Attempt(user, campaignId, idempotencyKey);
            try {
                ParticipationOutcome outcome = attempt.run();
                playType = attempt.playType;
                resultTag = outcome.result();
                store(user.userId(), idempotencyKey, StoredResult.success(outcome));
                return outcome;
            } catch (BizException e) {
                playType = attempt.playType;
                resultTag = Integer.toString(e.getErrorCode().code());
                attempt.releaseMutex();
                if (isFinal(e.getErrorCode())) {
                    store(user.userId(), idempotencyKey, StoredResult.rejection(e));
                } else {
                    release(user.userId(), idempotencyKey);
                }
                throw e;
            } catch (RuntimeException e) {
                attempt.releaseMutex();
                release(user.userId(), idempotencyKey);
                log.error("Participation failed (campaign {}, user {})", campaignId, user.userId(), e);
                throw new BizException(CampaignErrorCode.PARTICIPATION_SYSTEM_BUSY, null, null, e);
            }
        } finally {
            meterRegistry.counter("mkt_participation_total", "campaign", Long.toString(campaignId),
                    "play_type", playType, "result", resultTag).increment();
            sample.stop(meterRegistry.timer("mkt_participation_seconds", "play_type", playType));
        }
    }

    /**
     * One participation attempt; keeps the mutex claim so failures can release it.
     */
    private final class Attempt {

        private final UserPrincipal user;
        private final long campaignId;
        private final String idempotencyKey;
        private String playType = "UNKNOWN";
        private String claimedMutexGroup;

        private Attempt(UserPrincipal user, long campaignId, String idempotencyKey) {
            this.user = user;
            this.campaignId = campaignId;
            this.idempotencyKey = idempotencyKey;
        }

        ParticipationOutcome run() {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
            CampaignSnapshot campaign = cache.snapshot(campaignId)
                    .orElseThrow(() -> new BizException(CampaignErrorCode.CAMPAIGN_NOT_ACTIVE));
            playType = campaign.playType().name();
            if (!campaign.isActive(now)) {
                throw new BizException(CampaignErrorCode.CAMPAIGN_NOT_ACTIVE);
            }
            if (cache.isBlacklisted(BlacklistType.USER, Long.toString(user.userId()), now)
                    || cache.isBlacklisted(BlacklistType.IP, user.clientIp(), now)
                    || cache.isBlacklisted(BlacklistType.DEVICE, user.deviceId(), now)) {
                throw new BizException(CampaignErrorCode.PARTICIPANT_BLOCKED);
            }
            if (cache.countRequest(campaignId, user.userId(), now.getEpochSecond())
                    > settings.participationUserQps()) {
                throw new BizException(CampaignErrorCode.PARTICIPATION_RATE_LIMITED);
            }
            checkEligibility(campaign);
            claimMutex(campaign);

            int total = cache.userTotal(campaignId, user.userId());
            if (total >= campaign.limitTotal()) {
                throw new BizException(CampaignErrorCode.TOTAL_LIMIT_EXCEEDED);
            }
            Optional<PrizeMeta> drawn = PlayStrategies.of(campaign.playType()).draw(campaign, random::nextInt);
            if (campaign.playType() == PlayType.COUPON_CLAIM
                    && drawn.isPresent() && cache.remainingStock(campaignId, drawn.get().id()) <= 0) {
                // cheap pre-check: once sold out, requests never reach the broker (ADR-0002)
                throw new BizException(CampaignErrorCode.SOLD_OUT);
            }

            LocalDate bizDate = BusinessClock.bizDate(now);
            ParticipationRequest request = new ParticipationRequest(idGenerator.nextId(), campaignId, user.userId(),
                    campaign.playType(), drawn.map(PrizeMeta::id).orElse(0L),
                    drawn.map(PrizeMeta::unitCostCents).orElse(0L), bizDate, idempotencyKey, user.clientIp(),
                    user.deviceId(), now);
            Deduction deduction = deduct(request);
            if (!deduction.succeeded()) {
                throw new BizException(deduction.code().errorCode());
            }
            boolean win = deduction.prizeId() != 0;
            if (!win) {
                // a MISS does not occupy the mutex group (PRD 6.7 rule 6, C1)
                releaseMutex();
            }
            Integer remainingToday = campaign.limitDaily() > 0
                    ? Math.max(0, campaign.limitDaily() - deduction.dailyCount()) : null;
            PrizeView prize = win ? campaign.prize(deduction.prizeId())
                    .map(p -> new PrizeView(p.id(), p.name(), p.couponType())).orElse(null) : null;
            return new ParticipationOutcome(request.participationId(), win ? "WIN" : "MISS", prize,
                    Math.max(0, campaign.limitTotal() - deduction.seq()), remainingToday, win ? "PENDING" : "NONE");
        }

        private Deduction deduct(ParticipationRequest request) {
            try {
                return messages.sendAndDeduct(request, () -> cache.deduct(request));
            } catch (DeductionUncertainException e) {
                // the deduction may have run; its journal entry is the truth (also used by the broker check-back)
                Optional<JournalEntry> entry = cache.journal(campaignId, request.participationId());
                if (entry.isPresent()) {
                    log.warn("Participation {} outcome recovered from the journal", request.participationId(), e);
                    JournalEntry j = entry.get();
                    return new Deduction(Deduction.Code.OK, j.seq(), j.prizeId(),
                            cache.userDaily(campaignId, user.userId(), j.bizDate()));
                }
                throw new BizException(CampaignErrorCode.PARTICIPATION_SYSTEM_BUSY, null, null, e);
            }
        }

        private void checkEligibility(CampaignSnapshot campaign) {
            if (!campaign.hasEligibilityRules()) {
                return;
            }
            Verdict verdict;
            try {
                verdict = eligibility.check(user.userId(), campaign);
            } catch (EligibilityUnavailableException e) {
                log.warn("Eligibility unavailable for campaign {}: {}", campaignId, e.toString());
                throw new BizException(CampaignErrorCode.ELIGIBILITY_UNAVAILABLE);
            }
            switch (verdict) {
                case ELIGIBLE -> { }
                case MEMBER_LEVEL -> throw new BizException(CampaignErrorCode.MEMBER_LEVEL_NOT_MET);
                case NEW_CUSTOMER -> throw new BizException(CampaignErrorCode.NEW_CUSTOMER_ONLY);
                case AUDIENCE -> throw new BizException(CampaignErrorCode.AUDIENCE_NOT_MATCHED);
                // an unknown user fails the first threshold the campaign has
                case USER_NOT_FOUND -> throw new BizException(campaign.minMemberLevel() != null
                        ? CampaignErrorCode.MEMBER_LEVEL_NOT_MET
                        : campaign.newCustomerOnly() ? CampaignErrorCode.NEW_CUSTOMER_ONLY
                        : CampaignErrorCode.AUDIENCE_NOT_MATCHED);
            }
        }

        private void claimMutex(CampaignSnapshot campaign) {
            if (campaign.mutexGroup() == null) {
                return;
            }
            MutexClaim claim = cache.claimMutex(campaign.mutexGroup(), user.userId(), campaignId);
            if (claim == MutexClaim.TAKEN) {
                throw new BizException(CampaignErrorCode.MUTEX_CAMPAIGN_JOINED);
            }
            if (claim == MutexClaim.CLAIMED) {
                claimedMutexGroup = campaign.mutexGroup();
            }
        }

        void releaseMutex() {
            if (claimedMutexGroup != null) {
                try {
                    cache.releaseMutex(claimedMutexGroup, user.userId(), campaignId);
                } catch (DataAccessException e) {
                    log.warn("Cannot release mutex {} for user {}", claimedMutexGroup, user.userId(), e);
                }
                claimedMutexGroup = null;
            }
        }
    }

    private Optional<String> claim(long userId, String key) {
        try {
            return cache.claimIdempotency(userId, key);
        } catch (DataAccessException e) {
            throw new BizException(CampaignErrorCode.PARTICIPATION_SYSTEM_BUSY, null, null, e);
        }
    }

    private ParticipationOutcome replay(String stored) {
        if (ParticipationCache.PROCESSING.equals(stored)) {
            throw new BizException(CampaignErrorCode.PARTICIPATION_PROCESSING);
        }
        StoredResult result;
        try {
            result = objectMapper.readValue(stored, StoredResult.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable stored participation result", e);
        }
        if (result.outcome() != null) {
            return result.outcome();
        }
        throw new BizException(CampaignErrorCode.fromCode(result.errorCode()), result.message());
    }

    private void store(long userId, String key, StoredResult result) {
        try {
            cache.storeIdempotency(userId, key, objectMapper.writeValueAsString(result));
        } catch (JsonProcessingException | DataAccessException e) {
            // the DB unique key (uk_user_idem) still prevents a duplicate participation from being persisted
            log.warn("Cannot store the idempotent result for user {}", userId, e);
        }
    }

    private void release(long userId, String key) {
        try {
            cache.releaseIdempotency(userId, key);
        } catch (DataAccessException e) {
            log.warn("Cannot release Idempotency-Key for user {}", userId, e);
        }
    }

    /**
     * Rejections that will not change on retry are kept with the key; transient ones are not (PRD CMP-404).
     */
    static boolean isFinal(ErrorCode code) {
        return code != CampaignErrorCode.CAMPAIGN_NOT_ACTIVE
                && code != CampaignErrorCode.PARTICIPATION_RATE_LIMITED
                && code != CampaignErrorCode.ELIGIBILITY_UNAVAILABLE
                && code != CampaignErrorCode.PARTICIPATION_SYSTEM_BUSY
                && code != CampaignErrorCode.PARTICIPATION_PROCESSING;
    }

    /**
     * What is kept for an {@code Idempotency-Key}: the outcome, or the rejection code and message.
     */
    record StoredResult(ParticipationOutcome outcome, Integer errorCode, String message) {

        static StoredResult success(ParticipationOutcome outcome) {
            return new StoredResult(outcome, null, null);
        }

        static StoredResult rejection(BizException e) {
            return new StoredResult(null, e.getErrorCode().code(), e.getMessage());
        }
    }
}
