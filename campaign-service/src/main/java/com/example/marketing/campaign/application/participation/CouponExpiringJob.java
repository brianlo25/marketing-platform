package com.example.marketing.campaign.application.participation;

import com.example.marketing.campaign.domain.participation.UserCoupon;
import com.example.marketing.campaign.domain.port.CampaignEventPublisher;
import com.example.marketing.campaign.domain.port.CampaignJobLockKeys;
import com.example.marketing.campaign.domain.port.UserCouponRepository;
import com.example.marketing.common.lock.JobLock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Hourly expiring-coupon notices (PRD CMP-308, 6.6 rule 4): every AVAILABLE coupon ending within 24 hours gets one
 * {@code MKT_COUPON_EXPIRING}; the flag and the outbox event commit together, so a rerun never sends twice.
 */
@Service
public class CouponExpiringJob {

    public static final String LOCK_NAME = "coupon-expiring-job";
    static final Duration WINDOW = Duration.ofHours(24);
    static final int BATCH = 500;
    static final int MAX_BATCHES = 200;
    private static final Logger log = LoggerFactory.getLogger(CouponExpiringJob.class);

    private final UserCouponRepository coupons;
    private final CampaignEventPublisher events;
    private final JobLock jobLock;
    private final CampaignJobLockKeys lockKeys;
    private final TransactionTemplate tx;
    private final Clock clock;

    public CouponExpiringJob(UserCouponRepository coupons, CampaignEventPublisher events, JobLock jobLock,
                             CampaignJobLockKeys lockKeys, TransactionTemplate tx, Clock clock) {
        this.coupons = coupons;
        this.events = events;
        this.jobLock = jobLock;
        this.lockKeys = lockKeys;
        this.tx = tx;
        this.clock = clock;
    }

    /**
     * @return notices sent by this run (-1 when another replica holds the lock)
     */
    public int runOnce() {
        int[] sent = {0};
        boolean ran = jobLock.runExclusive(lockKeys.lockKey(LOCK_NAME), () -> {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
            for (int i = 0; i < MAX_BATCHES; i++) {
                List<UserCoupon> batch = coupons.findExpiring(now, now.plus(WINDOW), BATCH);
                for (UserCoupon coupon : batch) {
                    Boolean notified = tx.execute(s -> {
                        if (!coupons.markExpiringNotified(coupon.id(), now)) {
                            return false;
                        }
                        events.couponExpiring(coupon);
                        return true;
                    });
                    if (Boolean.TRUE.equals(notified)) {
                        sent[0]++;
                    }
                }
                if (batch.size() < BATCH) {
                    break;
                }
            }
            if (sent[0] > 0) {
                log.info("{} expiring-coupon notices sent", sent[0]);
            }
        });
        return ran ? sent[0] : -1;
    }
}
