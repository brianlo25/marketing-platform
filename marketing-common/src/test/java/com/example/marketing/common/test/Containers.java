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
    public static final DockerImageName ELASTICSEARCH_IMAGE =
            DockerImageName.parse("docker.elastic.co/elasticsearch/elasticsearch:8.10.4");
    public static final int ELASTICSEARCH_PORT = 9200;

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

    /**
     * Elasticsearch 8, single node, security off (PRD Q15), 512 MB heap, data on tmpfs, disk watermarks off.
     * Point {@code spring.elasticsearch.uris} at {@link #elasticsearchUri}.
     */
    @SuppressWarnings("resource")
    public static GenericContainer<?> elasticsearch() {
        return new GenericContainer<>(ELASTICSEARCH_IMAGE)
                .withExposedPorts(ELASTICSEARCH_PORT)
                .withEnv("discovery.type", "single-node")
                .withEnv("xpack.security.enabled", "false")
                .withEnv("xpack.security.enrollment.enabled", "false")
                .withEnv("cluster.routing.allocation.disk.threshold_enabled", "false")
                .withEnv("ingest.geoip.downloader.enabled", "false")
                .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
                .withTmpFs(Map.of("/usr/share/elasticsearch/data", "rw,mode=1777"))
                .waitingFor(org.testcontainers.containers.wait.strategy.Wait.forHttp("/_cluster/health")
                        .forPort(ELASTICSEARCH_PORT).forStatusCode(200))
                .withStartupTimeout(Duration.ofMinutes(3));
    }

    public static String elasticsearchUri(GenericContainer<?> container) {
        return "http://" + container.getHost() + ":" + container.getMappedPort(ELASTICSEARCH_PORT);
    }
}
