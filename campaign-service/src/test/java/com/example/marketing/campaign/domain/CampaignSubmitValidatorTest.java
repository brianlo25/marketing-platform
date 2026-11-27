package com.example.marketing.campaign.domain;

import static com.example.marketing.campaign.domain.CampaignFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.campaign.domain.model.Campaign;
import com.example.marketing.campaign.domain.model.CampaignDraft;
import com.example.marketing.campaign.domain.model.CouponType;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.model.PrizeDraft;
import com.example.marketing.campaign.domain.model.ValidityType;
import com.example.marketing.common.error.FieldViolation;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

class CampaignSubmitValidatorTest {

    private static final BigDecimal SHIPPING = new BigDecimal("60.00");

    private static List<FieldViolation> validate(CampaignDraft draft) {
        return CampaignSubmitValidator.validate(Campaign.newDraft(1L, draft, CampaignFixtures.ids(), "op", NOW),
                NOW, SHIPPING);
    }

    private static List<String> fields(CampaignDraft draft) {
        return validate(draft).stream().map(FieldViolation::field).toList();
    }

    private static CampaignDraft couponClaimWith(UnaryOperator<CampaignDraftBuilder> change) {
        return change.apply(CampaignDraftBuilder.from(CampaignFixtures.couponClaim())).build();
    }

    private static PrizeDraft prize(CouponType type, BigDecimal face, BigDecimal percent, BigDecimal maxDiscount) {
        return new PrizeDraft("p", null, 10, type, face, percent, BigDecimal.ZERO, maxDiscount,
                ValidityType.RELATIVE, null, null, 7);
    }

    @Test
    void validCampaignsPass() {
        assertThat(validate(CampaignFixtures.couponClaim())).isEmpty();
        assertThat(validate(CampaignFixtures.lottery(List.of(
                CampaignFixtures.lotteryPrize("a", 1000, CouponType.FIXED_AMOUNT),
                CampaignFixtures.lotteryPrize("b", 9000, CouponType.PERCENTAGE))))).isEmpty();
    }

    @Test
    void emptyDraftReportsEveryMissingField() {
        CampaignDraft empty = new CampaignDraft("", null, PlayType.COUPON_CLAIM, null, null, null, null, false, null,
                null, null, null, List.of());

        assertThat(fields(empty)).containsExactlyInAnyOrder("name", "startAt", "endAt", "limits.total", "prizes");
    }

    @Test
    void timeMustBeOrderedAndInTheFuture() {
        assertThat(fields(couponClaimWith(b -> b.startAt(NOW.plus(Duration.ofDays(3)))))).containsExactly("endAt");
        assertThat(validate(couponClaimWith(b -> b.startAt(NOW.minus(Duration.ofDays(3)))
                .endAt(NOW.minusSeconds(1)))))
                .extracting(FieldViolation::message).containsExactly("must be in the future");
        // a start time in the past is allowed: the campaign starts on the next scheduler run
        assertThat(validate(couponClaimWith(b -> b.startAt(NOW.minus(Duration.ofDays(1)))))).isEmpty();
    }

    @Test
    void dailyLimitMustNotExceedTotal() {
        assertThat(fields(couponClaimWith(b -> b.limitTotal(2).limitDaily(3)))).containsExactly("limits.daily");
        assertThat(fields(couponClaimWith(b -> b.limitTotal(0)))).containsExactly("limits.total");
        assertThat(validate(couponClaimWith(b -> b.limitTotal(3).limitDaily(3)))).isEmpty();
    }

    @Test
    void couponClaimNeedsExactlyOnePrizeWithoutProbability() {
        PrizeDraft second = CampaignFixtures.fixedAmountPrize(5);
        assertThat(fields(couponClaimWith(b -> b.prizes(List.of(second, second))))).containsExactly("prizes");

        PrizeDraft withProbability = new PrizeDraft("p", 100, 10, CouponType.FIXED_AMOUNT, BigDecimal.TEN, null,
                BigDecimal.ZERO, null, ValidityType.RELATIVE, null, null, 7);
        assertThat(fields(couponClaimWith(b -> b.prizes(List.of(withProbability)))))
                .containsExactly("prizes[0].probabilityBp");
    }

    @Test
    void lotteryProbabilitiesAreRequiredAndCapped() {
        assertThat(fields(CampaignFixtures.lottery(List.of(
                CampaignFixtures.lotteryPrize("a", 6000, CouponType.FIXED_AMOUNT),
                CampaignFixtures.lotteryPrize("b", 4001, CouponType.FIXED_AMOUNT))))).containsExactly("prizes");

        PrizeDraft noProbability = new PrizeDraft("p", null, 10, CouponType.FIXED_AMOUNT, BigDecimal.TEN, null,
                BigDecimal.ZERO, null, ValidityType.RELATIVE, null, null, 7);
        assertThat(fields(CampaignFixtures.lottery(List.of(noProbability)))).containsExactly("prizes[0].probabilityBp");

        List<PrizeDraft> eleven = Collections.nCopies(11,
                CampaignFixtures.lotteryPrize("x", 100, CouponType.FREE_SHIPPING));
        assertThat(fields(CampaignFixtures.lottery(eleven))).containsExactly("prizes");
    }

    @Test
    void couponTypeSpecificFields() {
        assertThat(fields(couponClaimWith(b -> b.prizes(List.of(prize(CouponType.FIXED_AMOUNT, null, null, null))))))
                .containsExactly("prizes[0].coupon.faceValue");
        assertThat(fields(couponClaimWith(b -> b.prizes(List.of(
                prize(CouponType.PERCENTAGE, null, new BigDecimal("15"), null))))))
                .containsExactly("prizes[0].coupon.maxDiscount");
        assertThat(fields(couponClaimWith(b -> b.prizes(List.of(
                prize(CouponType.PERCENTAGE, null, new BigDecimal("100"), BigDecimal.TEN))))))
                .containsExactly("prizes[0].coupon.discountPercent");
        assertThat(fields(couponClaimWith(b -> b.budgetAmount(null)
                .prizes(List.of(prize(CouponType.FREE_SHIPPING, null, null, null)))))).isEmpty();
        assertThat(fields(couponClaimWith(b -> b.prizes(List.of(prize(null, null, null, null))))))
                .containsExactly("prizes[0].coupon.type");
    }

    @Test
    void stockAndValidityAreRequired() {
        PrizeDraft noStock = new PrizeDraft("p", null, null, CouponType.FIXED_AMOUNT, BigDecimal.TEN, null,
                BigDecimal.ZERO, null, ValidityType.RELATIVE, null, null, 7);
        assertThat(fields(couponClaimWith(b -> b.prizes(List.of(noStock))))).containsExactly("prizes[0].stockTotal");

        PrizeDraft noDays = new PrizeDraft("p", null, 1, CouponType.FIXED_AMOUNT, BigDecimal.TEN, null,
                BigDecimal.ZERO, null, ValidityType.RELATIVE, null, null, null);
        assertThat(fields(couponClaimWith(b -> b.prizes(List.of(noDays)))))
                .containsExactly("prizes[0].coupon.validity.days");

        PrizeDraft inverted = new PrizeDraft("p", null, 1, CouponType.FIXED_AMOUNT, BigDecimal.TEN, null,
                BigDecimal.ZERO, null, ValidityType.FIXED, NOW.plus(Duration.ofDays(5)), NOW.plus(Duration.ofDays(4)),
                null);
        assertThat(fields(couponClaimWith(b -> b.prizes(List.of(inverted)))))
                .containsExactly("prizes[0].coupon.validity.to");

        PrizeDraft fixedOk = new PrizeDraft("p", null, 1, CouponType.FIXED_AMOUNT, BigDecimal.TEN, null,
                BigDecimal.ZERO, null, ValidityType.FIXED, NOW, NOW.plus(Duration.ofDays(30)), null);
        assertThat(fields(couponClaimWith(b -> b.prizes(List.of(fixedOk))))).isEmpty();
    }

    @Test
    void budgetMustCoverTheCheapestPrize() {
        // the only prize costs 100.00 (face value)
        assertThat(fields(couponClaimWith(b -> b.budgetAmount(new BigDecimal("99.99"))))).containsExactly("budgetAmount");
        assertThat(validate(couponClaimWith(b -> b.budgetAmount(new BigDecimal("100.00"))))).isEmpty();
        // FREE_SHIPPING costs the configured shipping cap
        assertThat(fields(couponClaimWith(b -> b.budgetAmount(new BigDecimal("59.99"))
                .prizes(List.of(prize(CouponType.FREE_SHIPPING, null, null, null)))))).containsExactly("budgetAmount");
    }

    @Test
    void unitCostPolicyFollowsThePrd() {
        Campaign lottery = Campaign.newDraft(1L, CampaignFixtures.lottery(List.of(
                CampaignFixtures.lotteryPrize("fixed", 100, CouponType.FIXED_AMOUNT),
                CampaignFixtures.lotteryPrize("percent", 100, CouponType.PERCENTAGE),
                CampaignFixtures.lotteryPrize("ship", 100, CouponType.FREE_SHIPPING))), CampaignFixtures.ids(),
                "op", NOW);

        assertThat(lottery.getPrizes()).extracting(p -> UnitCostPolicy.unitCost(p, SHIPPING))
                .containsExactly(new BigDecimal("50.00"), new BigDecimal("200.00"), SHIPPING);
    }

    /**
     * Small copy-with helper for drafts.
     */
    record CampaignDraftBuilder(CampaignDraft d, java.time.Instant startAt, java.time.Instant endAt,
                                BigDecimal budgetAmount, Integer limitTotal, Integer limitDaily,
                                List<PrizeDraft> prizes) {

        static CampaignDraftBuilder from(CampaignDraft d) {
            return new CampaignDraftBuilder(d, d.startAt(), d.endAt(), d.budgetAmount(), d.limitTotal(),
                    d.limitDaily(), d.prizes());
        }

        CampaignDraftBuilder startAt(java.time.Instant v) {
            return new CampaignDraftBuilder(d, v, endAt, budgetAmount, limitTotal, limitDaily, prizes);
        }

        CampaignDraftBuilder endAt(java.time.Instant v) {
            return new CampaignDraftBuilder(d, startAt, v, budgetAmount, limitTotal, limitDaily, prizes);
        }

        CampaignDraftBuilder budgetAmount(BigDecimal v) {
            return new CampaignDraftBuilder(d, startAt, endAt, v, limitTotal, limitDaily, prizes);
        }

        CampaignDraftBuilder limitTotal(Integer v) {
            return new CampaignDraftBuilder(d, startAt, endAt, budgetAmount, v, limitDaily, prizes);
        }

        CampaignDraftBuilder limitDaily(Integer v) {
            return new CampaignDraftBuilder(d, startAt, endAt, budgetAmount, limitTotal, v, prizes);
        }

        CampaignDraftBuilder prizes(List<PrizeDraft> v) {
            return new CampaignDraftBuilder(d, startAt, endAt, budgetAmount, limitTotal, limitDaily, v);
        }

        CampaignDraft build() {
            return new CampaignDraft(d.name(), d.description(), d.playType(), startAt, endAt, budgetAmount,
                    d.minMemberLevel(), d.newCustomerOnly(), d.audienceId(), limitTotal, limitDaily, d.mutexGroup(),
                    prizes);
        }
    }
}
