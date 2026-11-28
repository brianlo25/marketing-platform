package com.example.marketing.campaign.interfaces.job;

import com.example.marketing.campaign.application.CampaignLifecycleJob;
import com.example.marketing.campaign.application.participation.BlacklistService;
import com.example.marketing.campaign.application.participation.CouponExpireJob;
import com.example.marketing.campaign.application.participation.CouponExpiringJob;
import com.example.marketing.campaign.application.participation.ReconcileService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Triggers the scheduled jobs. Disabled with {@code mkt.campaign.jobs.enabled=false} (tests call the jobs
 * directly).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "mkt.campaign.jobs", name = "enabled", havingValue = "true", matchIfMissing = true)
public class CampaignJobScheduler {

    private final CampaignLifecycleJob lifecycleJob;
    private final ReconcileService reconcile;
    private final BlacklistService blacklist;
    private final CouponExpireJob couponExpire;
    private final CouponExpiringJob couponExpiring;

    public CampaignJobScheduler(CampaignLifecycleJob lifecycleJob, ReconcileService reconcile,
                                BlacklistService blacklist, CouponExpireJob couponExpire,
                                CouponExpiringJob couponExpiring) {
        this.lifecycleJob = lifecycleJob;
        this.reconcile = reconcile;
        this.blacklist = blacklist;
        this.couponExpire = couponExpire;
        this.couponExpiring = couponExpiring;
    }

    @Scheduled(fixedDelayString = "${mkt.campaign.jobs.coupon-expiring-interval:PT1H}",
            initialDelayString = "${mkt.campaign.jobs.initial-delay:PT10S}")
    public void couponExpiring() {
        couponExpiring.runOnce();
    }

    @Scheduled(fixedDelayString = "${mkt.campaign.jobs.lifecycle-interval:PT60S}",
            initialDelayString = "${mkt.campaign.jobs.initial-delay:PT10S}")
    public void lifecycle() {
        lifecycleJob.runOnce();
    }

    @Scheduled(fixedDelayString = "${mkt.campaign.jobs.reconcile-interval:PT5M}",
            initialDelayString = "${mkt.campaign.jobs.initial-delay:PT10S}")
    public void reconcile() {
        reconcile.runScheduled();
    }

    @Scheduled(fixedDelayString = "${mkt.campaign.jobs.blacklist-sync-interval:PT60S}",
            initialDelayString = "${mkt.campaign.jobs.initial-delay:PT10S}")
    public void blacklistSync() {
        blacklist.syncAll();
    }

    @Scheduled(fixedDelayString = "${mkt.campaign.jobs.coupon-expire-interval:PT1H}",
            initialDelayString = "${mkt.campaign.jobs.initial-delay:PT10S}")
    public void couponExpire() {
        couponExpire.runOnce();
    }
}
