package com.example.marketing.gateway;

import com.example.marketing.common.test.Containers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;

/**
 * M0 skeleton checks for the gateway: probes and metrics.
 */
// Metrics export and tracing are off in tests by default; the skeleton tests verify both.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApplicationIT {

    @ServiceConnection(name = "redis")
    static final GenericContainer<?> REDIS = Containers.redis();

    static {
        REDIS.start();
    }

    @Autowired
    private WebTestClient webClient;

    @Test
    void readinessAndLivenessProbesAreUp() {
        webClient.get().uri("/actuator/health/readiness").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("UP");
        webClient.get().uri("/actuator/health/liveness").exchange()
                .expectStatus().isOk();
    }

    @Test
    void prometheusIsExposed() {
        webClient.get().uri("/actuator/prometheus").exchange().expectStatus().isOk();
    }
}
