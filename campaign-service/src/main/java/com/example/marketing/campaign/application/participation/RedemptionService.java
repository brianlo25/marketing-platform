package com.example.marketing.campaign.application.participation;

import com.example.marketing.campaign.domain.participation.RedemptionRules;
import com.example.marketing.campaign.domain.participation.RedemptionRules.FailReason;
import com.example.marketing.campaign.domain.participation.UserCoupon;
import com.example.marketing.campaign.domain.port.CampaignEventPublisher;
import com.example.marketing.campaign.domain.port.RedemptionRepository;
import com.example.marketing.campaign.domain.port.UserCouponRepository;
import com.example.marketing.common.id.IdGenerator;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Coupon redemption by {@code ORDER_PAID} (PRD CMP-309, 6.7). One {@code coupon_redemption} row per order
 * ({@code uk_order}) makes it idempotent; a failed check is recorded with its reason and counted, and the order
 * itself is not rolled back (mock orders are already paid).
 */
@Service
public class RedemptionService {

    public static final String SUCCESS = "SUCCESS";
    public static final String FAILED = "FAILED";
    private static final Logger log = LoggerFactory.getLogger(RedemptionService.class);

    private final UserCouponRepository coupons;
    private final RedemptionRepository redemptions;
    private final CampaignEventPublisher events;
    private final IdGenerator idGenerator;
    private final TransactionTemplate tx;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public RedemptionService(UserCouponRepository coupons, RedemptionRepository redemptions,
                             CampaignEventPublisher events, IdGenerator idGenerator, TransactionTemplate tx,
                             MeterRegistry meterRegistry, Clock clock) {
        this.coupons = coupons;
        this.redemptions = redemptions;
        this.events = events;
        this.idGenerator = idGenerator;
        this.tx = tx;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    /**
     * @return {@code SUCCESS}, {@code FAILED}, or {@code null} for an order without coupons
     */
    public String redeem(long orderId, long userId, BigDecimal amount, List<Long> couponIds, Instant paidAt) {
        if (couponIds == null || couponIds.isEmpty()) {
            return null;
        }
        String done = redemptions.resultOf(orderId);
        if (done != null) {
            return done;
        }
        List<Long> ids = List.copyOf(new LinkedHashSet<>(couponIds));
        Instant at = (paidAt == null ? clock.instant() : paidAt).truncatedTo(ChronoUnit.MILLIS);
        List<UserCoupon> found = coupons.findByIds(ids);
        Optional<FailReason> failure = RedemptionRules.check(userId, amount, ids.size(), found, at);
        if (failure.isEmpty()) {
            Boolean redeemed = tx.execute(s -> {
                if (!redemptions.insert(idGenerator.nextId(), orderId, userId, amount, ids, SUCCESS, null, now())) {
                    return null;
                }
                if (coupons.markUsed(ids, orderId, at) != ids.size()) {
                    // a coupon was used by another order meanwhile
                    s.setRollbackOnly();
                    return false;
                }
                found.forEach(coupon -> events.couponRedeemed(coupon, orderId, at));
                return true;
            });
            if (redeemed == null) {
                return redemptions.resultOf(orderId);
            }
            if (redeemed) {
                count(SUCCESS, "NONE");
                return SUCCESS;
            }
            failure = Optional.of(FailReason.COUPON_NOT_AVAILABLE);
        }
        String reason = failure.get().name();
        redemptions.insert(idGenerator.nextId(), orderId, userId, amount, ids, FAILED, reason, now());
        log.warn("Redemption of order {} failed: {}", orderId, reason);
        count(FAILED, reason);
        return FAILED;
    }

    private void count(String result, String reason) {
        meterRegistry.counter("mkt_coupon_redemption_total", "result", result, "reason", reason).increment();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
