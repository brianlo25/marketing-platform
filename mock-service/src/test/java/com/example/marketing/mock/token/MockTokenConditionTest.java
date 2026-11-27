package com.example.marketing.mock.token;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

/**
 * PRD PLT-006: the token API exists only when the local profile turns it on.
 */
class MockTokenConditionTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withBean(Clock.class, Clock::systemUTC)
            .withUserConfiguration(MockTokenController.class);

    @Test
    void offUnlessEnabled() {
        runner.run(context -> assertThat(context).doesNotHaveBean(MockTokenController.class));
        runner.withPropertyValues("mkt.mock.tokens.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(MockTokenController.class));
    }

    @Test
    void onWhenEnabledWithKeys() {
        runner.withPropertyValues("mkt.mock.tokens.enabled=true",
                        "mkt.mock.tokens.admin.issuer=mkt-admin",
                        "mkt.mock.tokens.admin.secret=unit-admin-key-0123456789abcdefghijkl",
                        "mkt.mock.tokens.app.issuer=mkt-app",
                        "mkt.mock.tokens.app.secret=unit-app-key-0123456789abcdefghijklmn")
                .run(context -> assertThat(context).hasSingleBean(MockTokenController.class));
    }
}
