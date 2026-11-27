package com.example.marketing.audience.domain.profile;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.audience.domain.profile.EligibilityRules.FailedRule;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EligibilityRulesTest {

    private static final Instant NOW = Instant.parse("2026-11-11T02:00:00Z");

    private static UserProfile profile(MemberLevel level, Duration registeredAgo, int orders) {
        return new UserProfile(1L, level, "U", null, null, NOW.minus(registeredAgo), orders, NOW);
    }

    @ParameterizedTest
    @CsvSource({"NORMAL, GOLD, false", "SILVER, GOLD, false", "GOLD, GOLD, true", "PLATINUM, GOLD, true",
            "NORMAL, NORMAL, true"})
    void memberLevelIsOrdered(MemberLevel level, MemberLevel required, boolean eligible) {
        assertThat(EligibilityRules.check(profile(level, Duration.ofDays(100), 3), required, false, NOW).isEmpty())
                .isEqualTo(eligible);
    }

    @Test
    void newCustomerMeansRegisteredWithin30DaysWithoutPaidOrders() {
        assertThat(EligibilityRules.isNewCustomer(profile(MemberLevel.NORMAL, Duration.ofDays(30), 0), NOW)).isTrue();
        assertThat(EligibilityRules.isNewCustomer(profile(MemberLevel.NORMAL, Duration.ofDays(30).plusSeconds(1), 0),
                NOW)).isFalse();
        assertThat(EligibilityRules.isNewCustomer(profile(MemberLevel.NORMAL, Duration.ofDays(1), 1), NOW)).isFalse();
    }

    @Test
    void rulesAreCheckedInOrder() {
        assertThat(EligibilityRules.check(null, MemberLevel.GOLD, true, NOW)).contains(FailedRule.USER_NOT_FOUND);
        UserProfile oldNormal = profile(MemberLevel.NORMAL, Duration.ofDays(400), 5);
        assertThat(EligibilityRules.check(oldNormal, MemberLevel.GOLD, true, NOW)).contains(FailedRule.MEMBER_LEVEL);
        assertThat(EligibilityRules.check(oldNormal, null, true, NOW)).contains(FailedRule.NEW_CUSTOMER);
        assertThat(EligibilityRules.check(oldNormal, null, false, NOW)).isEmpty();
    }
}
