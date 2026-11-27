package com.example.marketing.audience.support;

import com.example.marketing.common.test.Containers;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.lifecycle.Startables;

/**
 * Base class for integration tests: MySQL ({@code mkt_audience}) and Redis containers shared by all tests of the
 * module (singleton containers, started once per JVM).
 */
// Metrics export and tracing are off in tests by default; the skeleton tests verify both.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class IntegrationTestBase {

    @ServiceConnection
    protected static final MySQLContainer<?> MYSQL = Containers.mysql("mkt_audience");

    @ServiceConnection(name = "redis")
    protected static final GenericContainer<?> REDIS = Containers.redis();

    static {
        Startables.deepStart(MYSQL, REDIS).join();
    }
}
