package com.example.marketing.reach.support;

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
 * Base class for integration tests: MySQL ({@code mkt_reach}), Redis, RocketMQ and Elasticsearch containers
 * shared by all tests of the module (singleton containers, started once per JVM). Scheduled jobs are off; tests
 * run them directly. audience-service, campaign-service and mock-service are {@link RemoteStub}.
 */
// Metrics export and tracing are off in tests by default; the skeleton tests verify both.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"mkt.reach.jobs.enabled=false", "mkt.es.rebuild-start-delay=500ms",
                "mkt.es.write-target-cache-ttl=300ms"})
public abstract class IntegrationTestBase {

    @ServiceConnection
    protected static final MySQLContainer<?> MYSQL = Containers.mysql("mkt_reach");

    @ServiceConnection(name = "redis")
    protected static final GenericContainer<?> REDIS = Containers.redis();

    protected static final RocketMqContainer ROCKETMQ = new RocketMqContainer();

    protected static final GenericContainer<?> ELASTICSEARCH = Containers.elasticsearch();

    static {
        Startables.deepStart(MYSQL, REDIS, ROCKETMQ, ELASTICSEARCH).join();
        ROCKETMQ.createTopic(MqTopics.REACH_DISPATCH, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.REACH_DELAYED, "DELAY");
        ROCKETMQ.createTopic(MqTopics.REACH_RECEIPT, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.REACH_RECORD_CHANGED, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.USER_EVENT, "NORMAL");
        // TRANSACTION in production (ADR-0002); the consumer side does not depend on the type
        ROCKETMQ.createTopic(MqTopics.CAMPAIGN_PARTICIPATED, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.CAMPAIGN_STATUS_CHANGED, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.COUPON_EXPIRING, "NORMAL");
    }

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        registry.add("rocketmq.name-server", ROCKETMQ::getNameServer);
        registry.add("spring.elasticsearch.uris", () -> Containers.elasticsearchUri(ELASTICSEARCH));
        for (String service : new String[]{"audience-service", "campaign-service", "mock-service"}) {
            registry.add("spring.cloud.discovery.client.simple.instances." + service + "[0].uri", RemoteStub::url);
        }
    }
}
