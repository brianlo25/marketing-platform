package com.example.marketing.campaign.support;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.common.test.Containers;
import com.example.marketing.common.test.RocketMqContainer;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.lifecycle.Startables;

/**
 * Base class for integration tests: MySQL ({@code mkt_campaign}), Redis and RocketMQ containers shared by all tests
 * of the module (singleton containers, started once per JVM). Scheduled jobs are off; tests run them directly.
 * audience-service is {@link AudienceStub}: eligibility and references go through the real Feign clients.
 */
// Metrics export and tracing are off in tests by default; the skeleton tests verify both.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "mkt.campaign.jobs.enabled=false")
public abstract class IntegrationTestBase {

    @ServiceConnection
    protected static final MySQLContainer<?> MYSQL = Containers.mysql("mkt_campaign");

    @ServiceConnection(name = "redis")
    protected static final GenericContainer<?> REDIS = Containers.redis();

    protected static final RocketMqContainer ROCKETMQ = new RocketMqContainer();

    static {
        Startables.deepStart(MYSQL, REDIS, ROCKETMQ).join();
        ROCKETMQ.createTopic(MqTopics.CAMPAIGN_STATUS_CHANGED, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.CAMPAIGN_PARTICIPATED, "TRANSACTION");
        ROCKETMQ.createTopic(MqTopics.REWARD_GRANT, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.USER_EVENT, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.COUPON_EXPIRING, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.COUPON_REDEEMED, "NORMAL");
    }

    @DynamicPropertySource
    static void rocketMq(DynamicPropertyRegistry registry) {
        registry.add("rocketmq.name-server", ROCKETMQ::getNameServer);
        registry.add("spring.cloud.discovery.client.simple.instances.audience-service[0].uri", AudienceStub::url);
    }
}
