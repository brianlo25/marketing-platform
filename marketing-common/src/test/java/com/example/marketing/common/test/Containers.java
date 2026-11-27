package com.example.marketing.common.test;

import java.time.Duration;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Shared Testcontainers definitions, published to the service modules through the marketing-common test-jar.
 * Images match deploy/docker-compose.yml.
 */
public final class Containers {

    public static final DockerImageName MYSQL_IMAGE = DockerImageName.parse("mysql:8.0.40");
    public static final DockerImageName REDIS_IMAGE = DockerImageName.parse("redis:7.4-alpine");

    private Containers() {
    }

    /**
     * MySQL 8 with utf8mb4 and UTC, using the given schema name (e.g. {@code mkt_campaign}).
     * The data directory lives on tmpfs: test data is throw-away, and on Docker Desktop with slow disk I/O
     * this cuts start-up from minutes to seconds.
     */
    @SuppressWarnings("resource")
    public static MySQLContainer<?> mysql(String database) {
        return new MySQLContainer<>(MYSQL_IMAGE)
                .withDatabaseName(database)
                .withTmpFs(Map.of("/var/lib/mysql", "rw"))
                .withCommand("--character-set-server=utf8mb4",
                        "--collation-server=utf8mb4_0900_ai_ci",
                        "--default-time-zone=+00:00",
                        "--skip-log-bin")
                .withStartupTimeout(Duration.ofMinutes(3));
    }

    /**
     * Redis 7; register with {@code @ServiceConnection(name = "redis")}.
     */
    @SuppressWarnings("resource")
    public static GenericContainer<?> redis() {
        return new GenericContainer<>(REDIS_IMAGE).withExposedPorts(6379);
    }
}
