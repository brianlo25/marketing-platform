package com.example.marketing.campaign.domain.participation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.campaign.domain.CampaignFixtures;
import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.model.Prize;
import com.example.marketing.campaign.domain.model.ValidityType;
import com.example.marketing.campaign.domain.participation.CampaignSnapshot.PrizeMeta;
import com.example.marketing.common.time.BusinessClock;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ParticipationRulesTest {

    private static final Instant NOW = Instant.parse("2026-11-11T02:00:00Z");

    private static CampaignSnapshot snapshot(PlayType type, List<PrizeMeta> prizes, CampaignStatus status) {
        return new CampaignSnapshot(1L, status, type, NOW.minusSeconds(60), NOW.plusSeconds(60), 1, 0, false, null,
                false, null, null, null, null, null, prizes);
    }

    @Test
    void lotteryDrawFollowsCumulativeBasisPoints() {
        PrizeMeta a = new PrizeMeta(1, "a", CouponType.FIXED_AMOUNT, 1000, 100);
        PrizeMeta b = new PrizeMeta(2, "b", CouponType.FIXED_AMOUNT, 2000, 100);
        CampaignSnapshot lottery = snapshot(PlayType.LOTTERY, List.of(a, b), CampaignStatus.RUNNING);
        LotteryStrategy strategy = new LotteryStrategy();

        assertThat(strategy.draw(lottery, bound -> 0)).contains(a);
        assertThat(strategy.draw(lottery, bound -> 999)).contains(a);
        assertThat(strategy.draw(lottery, bound -> 1000)).contains(b);
        assertThat(strategy.draw(lottery, bound -> 2999)).contains(b);
        assertThat(strategy.draw(lottery, bound -> 3000)).isEmpty();
        assertThat(strategy.draw(lottery, bound -> 9999)).isEmpty();
    }

    @Test
    void lotteryDistributionMatchesProbabilities() {
        PrizeMeta a = new PrizeMeta(1, "a", CouponType.FIXED_AMOUNT, 2500, 100);
        CampaignSnapshot lottery = snapshot(PlayType.LOTTERY, List.of(a), CampaignStatus.RUNNING);
        Random random = new Random(42);
        Map<Boolean, Integer> counts = new HashMap<>();
        for (int i = 0; i < 100_000; i++) {
            counts.merge(new LotteryStrategy().draw(lottery, random::nextInt).isPresent(), 1, Integer::sum);
        }
        assertThat(counts.get(true)).isBetween(24_000, 26_000);
    }

    @Test
    void couponClaimAlwaysDrawsItsOnlyPrize() {
        PrizeMeta only = new PrizeMeta(7, "only", CouponType.FREE_SHIPPING, 0, 6000);
        assertThat(new CouponClaimStrategy().draw(snapshot(PlayType.COUPON_CLAIM, List.of(only),
                CampaignStatus.RUNNING), bound -> 0)).contains(only);
    }

    @ParameterizedTest
    @CsvSource({
            "RUNNING, 0, true",
            "PUBLISHED, 0, true",
            "PUBLISHED, -61, false",
            "RUNNING, 60, false",
            "OFFLINE, 0, false",
            "ENDED, 0, false"})
    void activeMeansStatusAndExactTimeWindow(CampaignStatus status, long offsetSeconds, boolean active) {
        assertThat(snapshot(PlayType.COUPON_CLAIM, List.of(), status).isActive(NOW.plusSeconds(offsetSeconds)))
                .isEqualTo(active);
    }

    @Test
    void relativeValidityEndsAtTheEndOfTheNthBusinessDay() {
        Prize prize = Campaign.newDraft(1L, CampaignFixtures.couponClaim(), CampaignFixtures.ids(), "op",
                CampaignFixtures.NOW).getPrizes().get(0);
        // 7 days; issued 2026-11-11 23:30 Taipei → valid through 2026-11-17 23:59:59.999 Taipei
        Instant issued = Instant.parse("2026-11-11T15:30:00Z");
        CouponValidityPolicy.Validity validity = CouponValidityPolicy.of(prize, issued, BusinessClock.ZONE);
        assertThat(validity.from()).isEqualTo(issued);
        assertThat(validity.to()).isEqualTo(Instant.parse("2026-11-17T15:59:59.999Z"));
    }

    @Test
    void fixedValidityIsCopied() {
        Prize prize = Prize.builder().validType(ValidityType.FIXED).validFrom(NOW).validTo(NOW.plusSeconds(3600))
                .build();
        CouponValidityPolicy.Validity validity = CouponValidityPolicy.of(prize, NOW.plusSeconds(5), BusinessClock.ZONE);
        assertThat(validity.from()).isEqualTo(NOW);
        assertThat(validity.to()).isEqualTo(NOW.plusSeconds(3600));
    }

    @Test
    void reconcileNeverMakesMoreAvailable() {
        // Redis lost 3 deductions: remaining 8 but 5 issued + 0 pending of 10
        assertThat(ReconcilePolicy.compare(10, 8, 5, 0)).isEqualTo(
                new ReconcilePolicy.Decision(2, 5, 3, ReconcilePolicy.REDIS_DECREASED));
        // pending journal entries count as issued
        assertThat(ReconcilePolicy.compare(10, 5, 3, 2).action()).isEqualTo(ReconcilePolicy.NONE);
        // Redis issued more than the DB knows: undersold, no change
        assertThat(ReconcilePolicy.compare(10, 2, 5, 0)).isEqualTo(
                new ReconcilePolicy.Decision(8, 5, 0, ReconcilePolicy.UNDERSOLD));
        // decrease is capped by what is left
        assertThat(ReconcilePolicy.compare(10, 1, 10, 0).decrease()).isEqualTo(1);
    }

    @Test
    void journalEntryRoundTrip() {
        JournalEntry entry = JournalEntry.parse(99L, "1001|55|3|10000|2026-11-11|1762826400000|key-1234|LOTTERY");
        assertThat(entry).isEqualTo(new JournalEntry(99L, 1001L, 55L, 3, 10000L, LocalDate.parse("2026-11-11"),
                Instant.ofEpochMilli(1762826400000L), "key-1234", "LOTTERY"));
        assertThat(entry.isWin()).isTrue();

        Participation participation = Participation.fromJournal(7L, entry, Participation.SOURCE_RECONCILE, null, null);
        assertThat(participation.result()).isEqualTo(Participation.WIN);
        assertThat(participation.cost()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(participation.grantStatus()).isEqualTo(Participation.GRANT_PENDING);

        Participation miss = Participation.fromJournal(7L, JournalEntry.parse(98L,
                "1001|0|4|0|2026-11-11|1762826400000|key-1235|LOTTERY"), Participation.SOURCE_NORMAL, null, null);
        assertThat(miss.result()).isEqualTo(Participation.MISS);
        assertThat(miss.prizeId()).isNull();
        assertThat(miss.grantStatus()).isEqualTo(Participation.GRANT_NONE);

        assertThatThrownBy(() -> JournalEntry.parse(1L, "broken")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void couponIsReportedExpiredOnceItsEndPassed() {
        UserCoupon coupon = new UserCoupon(1, 2, 3, 4, 5, "c", CouponType.FIXED_AMOUNT, BigDecimal.TEN, null,
                BigDecimal.ZERO, null, NOW, NOW.plusSeconds(10), UserCoupon.AVAILABLE, null, null, NOW);
        assertThat(coupon.effectiveStatus(NOW.plusSeconds(10))).isEqualTo(UserCoupon.AVAILABLE);
        assertThat(coupon.effectiveStatus(NOW.plusSeconds(11))).isEqualTo(UserCoupon.EXPIRED);
        assertThat(Optional.of(coupon).map(c -> c.effectiveStatus(NOW)).get()).isEqualTo(UserCoupon.AVAILABLE);
    }
}
