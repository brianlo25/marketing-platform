package com.example.marketing.campaign.application.participation;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.participation.CouponValidityPolicy;
import com.example.marketing.campaign.domain.participation.Participation;
import com.example.marketing.campaign.domain.participation.UserCoupon;
import com.example.marketing.campaign.domain.port.CampaignRepository;
import com.example.marketing.campaign.domain.port.ParticipationRepository;
import com.example.marketing.campaign.domain.port.UserCouponRepository;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.mq.NonRetryableMessageException;
import com.example.marketing.common.time.BusinessClock;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Issues the coupon of a WIN participation into the user's wallet (PRD CMP-304). Idempotent through
 * {@code uk_participation_prize}; the coupon spec is copied from the prize at issue time.
 */
@Service
public class RewardGrantService {

    private final ParticipationRepository participations;
    private final CampaignRepository campaigns;
    private final UserCouponRepository coupons;
    private final IdGenerator idGenerator;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final MeterRegistry meterRegistry;

    public RewardGrantService(ParticipationRepository participations, CampaignRepository campaigns,
                              UserCouponRepository coupons, IdGenerator idGenerator, TransactionTemplate tx,
                              Clock clock, MeterRegistry meterRegistry) {
        this.participations = participations;
        this.campaigns = campaigns;
        this.coupons = coupons;
        this.idGenerator = idGenerator;
        this.tx = tx;
        this.clock = clock;
        this.meterRegistry = meterRegistry;
    }

    /**
     * @return whether a coupon was issued by this call
     */
    public boolean grant(long participationId) {
        Participation participation = participations.findById(participationId)
                .orElseThrow(() -> new IllegalStateException("Participation " + participationId + " not found"));
        if (!participation.isWin()) {
            throw new NonRetryableMessageException("Participation " + participationId + " did not win a prize");
        }
        if (Participation.GRANT_GRANTED.equals(participation.grantStatus())) {
            return false;
        }
        Campaign campaign = campaigns.findById(participation.campaignId())
                .orElseThrow(() -> new NonRetryableMessageException("Campaign " + participation.campaignId()
                        + " not found"));
        Prize prize = campaign.prize(participation.prizeId());
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        UserCoupon coupon = UserCoupon.issue(idGenerator.nextId(), participation, prize,
                CouponValidityPolicy.of(prize, now, BusinessClock.ZONE), now);
        Boolean issued = tx.execute(status -> {
            boolean inserted = coupons.insert(coupon);
            participations.markGranted(participationId, now);
            return inserted;
        });
        if (Boolean.TRUE.equals(issued)) {
            meterRegistry.timer("mkt_reward_grant_seconds")
                    .record(Duration.between(participation.participatedAt(), now));
        }
        return Boolean.TRUE.equals(issued);
    }
}
