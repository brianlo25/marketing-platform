package com.example.marketing.campaign.application.participation;

import com.example.marketing.campaign.domain.port.CampaignJobLockKeys;
import com.example.marketing.campaign.domain.port.UserCouponRepository;
import com.example.marketing.common.lock.JobLock;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Hourly AVAILABLE → EXPIRED update (PRD 6.6 rule 3). Queries already treat coupons past their end as expired.
 */
@Service
public class CouponExpireJob {

    public static final String LOCK_NAME = "coupon-expire-job";
    private static final int BATCH = 1000;
    private static final int MAX_BATCHES = 1000;
    private static final Logger log = LoggerFactory.getLogger(CouponExpireJob.class);

    private final UserCouponRepository coupons;
    private final JobLock jobLock;
    private final CampaignJobLockKeys lockKeys;
    private final Clock clock;

    public CouponExpireJob(UserCouponRepository coupons, JobLock jobLock, CampaignJobLockKeys lockKeys,
                           Clock clock) {
        this.coupons = coupons;
        this.jobLock = jobLock;
        this.lockKeys = lockKeys;
        this.clock = clock;
    }

    public boolean runOnce() {
        return jobLock.runExclusive(lockKeys.lockKey(LOCK_NAME), () -> {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
            int total = 0;
            for (int i = 0; i < MAX_BATCHES; i++) {
                int updated = coupons.expire(now, BATCH);
                total += updated;
                if (updated < BATCH) {
                    break;
                }
            }
            if (total > 0) {
                log.info("{} coupons expired", total);
            }
        });
    }
}
