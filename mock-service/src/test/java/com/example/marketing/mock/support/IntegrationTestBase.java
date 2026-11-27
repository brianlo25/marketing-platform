package com.example.marketing.mock.support;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.common.test.Containers;
import com.example.marketing.common.test.RocketMqContainer;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.lifecycle.Startables;

/**
 * Base class for integration tests: MySQL ({@code mkt_mock}) and RocketMQ containers shared by the module.
 */
// Metrics export and tracing are off in tests by default; the skeleton tests verify both.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class IntegrationTestBase {

    @ServiceConnection
    protected static final MySQLContainer<?> MYSQL = Containers.mysql("mkt_mock");

    protected static final RocketMqContainer ROCKETMQ = new RocketMqContainer();

    static {
        Startables.deepStart(MYSQL, ROCKETMQ).join();
        ROCKETMQ.createTopic(MqTopics.USER_EVENT, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.REACH_RECEIPT, "NORMAL");
    }

    @DynamicPropertySource
    static void rocketMq(DynamicPropertyRegistry registry) {
        registry.add("rocketmq.name-server", ROCKETMQ::getNameServer);
        // development tokens are on (the local profile turns them on; MockTokenConditionTest covers "off")
        registry.add("mkt.mock.tokens.enabled", () -> "true");
        registry.add("mkt.mock.tokens.admin.issuer", () -> "mkt-admin");
        registry.add("mkt.mock.tokens.admin.secret", () -> ADMIN_SECRET);
        registry.add("mkt.mock.tokens.app.issuer", () -> "mkt-app");
        registry.add("mkt.mock.tokens.app.secret", () -> APP_SECRET);
    }

    /** Test-only keys (not used anywhere else). */
    protected static final String ADMIN_SECRET = "test-admin-signing-key-0123456789abcdef";
    protected static final String APP_SECRET = "test-app-signing-key-0123456789abcdef-x";
}
