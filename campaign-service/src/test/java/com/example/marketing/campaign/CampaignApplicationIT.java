package com.example.marketing.campaign;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.id.CommonRedisKeys;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.id.SnowflakeIdGenerator;
import com.example.marketing.campaign.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * M0 skeleton checks: probes, Flyway schema, unified error response, metrics and Snowflake worker lease.
 */
class CampaignApplicationIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private IdGenerator idGenerator;

    @Autowired
    private StringRedisTemplate redis;

    @Test
    void readinessAndLivenessProbesAreUp() {
        ResponseEntity<String> readiness = rest.getForEntity("/actuator/health/readiness", String.class);
        ResponseEntity<String> liveness = rest.getForEntity("/actuator/health/liveness", String.class);

        assertThat(readiness.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(readiness.getBody()).contains("\"status\":\"UP\"");
        assertThat(liveness.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void flywayCreatesInfrastructureTables() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()", String.class);

        assertThat(tables).contains("outbox_message", "mq_consume_record", "mq_dead_letter", "flyway_schema_history");
    }

    @Test
    void unknownPathReturnsUnifiedNotFoundWithTraceId() throws Exception {
        ResponseEntity<String> response = rest.getForEntity("/api/v1/app/does-not-exist", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        JsonNode body = objectMapper.readTree(response.getBody());
        assertThat(body.path("code").asInt()).isEqualTo(CommonErrorCode.NOT_FOUND.code());
        assertThat(body.path("traceId").asText()).isNotBlank();
    }

    @Test
    void prometheusAndOpenApiAreExposed() {
        assertThat(rest.getForEntity("/actuator/prometheus", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(rest.getForEntity("/v3/api-docs", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void idGeneratorUsesRedisWorkerLease() {
        int workerId = SnowflakeIdGenerator.decode(idGenerator.nextId()).workerId();

        String lease = CommonRedisKeys.workerLease("campaign-service", workerId);
        assertThat(redis.hasKey(lease)).isTrue();
        assertThat(redis.getExpire(lease)).isPositive();
    }
}
