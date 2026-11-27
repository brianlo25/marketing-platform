package com.example.marketing.mock;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.id.SnowflakeIdGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import com.example.marketing.mock.support.IntegrationTestBase;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * Skeleton checks for mock-service.
 */
class MockApplicationIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private IdGenerator idGenerator;

    @Test
    void readinessProbeIsUp() {
        ResponseEntity<String> readiness = rest.getForEntity("/actuator/health/readiness", String.class);

        assertThat(readiness.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(readiness.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void unknownPathReturnsUnifiedNotFound() throws Exception {
        ResponseEntity<String> response = rest.getForEntity("/mock/v1/does-not-exist", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        JsonNode body = objectMapper.readTree(response.getBody());
        assertThat(body.path("code").asInt()).isEqualTo(CommonErrorCode.NOT_FOUND.code());
    }

    @Test
    void idGeneratorUsesFixedWorkerId() {
        assertThat(SnowflakeIdGenerator.decode(idGenerator.nextId()).workerId()).isEqualTo(1023);
    }
}
