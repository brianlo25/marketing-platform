package com.example.marketing.audience.support;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.audience.domain.port.UserProfileIndex;
import com.example.marketing.audience.infrastructure.es.UserProfileDocuments;
import com.example.marketing.common.test.Containers;
import com.example.marketing.common.test.RocketMqContainer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.lifecycle.Startables;

/**
 * Base class for integration tests: MySQL ({@code mkt_audience}), Redis, RocketMQ and Elasticsearch containers
 * shared by all tests of the module (singleton containers, started once per JVM). Scheduled jobs are off; tests
 * run them directly. The member system (mock-service) is {@link MockUserStub}.
 *
 * <p>Tests that write users straight into MySQL call {@link #indexUsers} so the read model sees them, as the
 * sync consumer would after a real change.
 */
// Metrics export and tracing are off in tests by default; the skeleton tests verify both.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"mkt.audience.jobs.enabled=false", "mkt.es.rebuild-start-delay=500ms",
                "mkt.es.write-target-cache-ttl=300ms"})
public abstract class IntegrationTestBase {

    @ServiceConnection
    protected static final MySQLContainer<?> MYSQL = Containers.mysql("mkt_audience");

    @ServiceConnection(name = "redis")
    protected static final GenericContainer<?> REDIS = Containers.redis();

    protected static final RocketMqContainer ROCKETMQ = new RocketMqContainer();

    protected static final GenericContainer<?> ELASTICSEARCH = Containers.elasticsearch();

    static {
        Startables.deepStart(MYSQL, REDIS, ROCKETMQ, ELASTICSEARCH).join();
        ROCKETMQ.createTopic(MqTopics.USER_EVENT, "NORMAL");
        // TRANSACTION in production (ADR-0002); the consumer side does not depend on the type
        ROCKETMQ.createTopic(MqTopics.CAMPAIGN_PARTICIPATED, "NORMAL");
        ROCKETMQ.createTopic(MqTopics.AUDIENCE_PROFILE_CHANGED, "NORMAL");
    }

    @Autowired
    protected UserProfileIndex userProfileIndex;
    @Autowired
    protected ElasticsearchClient elasticsearchClient;

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        registry.add("rocketmq.name-server", ROCKETMQ::getNameServer);
        registry.add("spring.cloud.discovery.client.simple.instances.mock-service[0].uri", MockUserStub::url);
        registry.add("spring.elasticsearch.uris", () -> Containers.elasticsearchUri(ELASTICSEARCH));
    }

    /**
     * Indexes the users from MySQL and refreshes the index so searches see them.
     */
    protected void indexUsers(Collection<Long> userIds) {
        List<Long> ids = new ArrayList<>(userIds);
        for (int from = 0; from < ids.size(); from += 500) {
            userProfileIndex.index(ids.subList(from, Math.min(ids.size(), from + 500)));
        }
        refreshUserProfiles();
    }

    protected void refreshUserProfiles() {
        try {
            elasticsearchClient.indices().refresh(r -> r.index(UserProfileDocuments.ALIAS));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
