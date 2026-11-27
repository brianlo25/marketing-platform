package com.example.marketing.gateway;

import com.example.marketing.gateway.support.GatewayTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * M0 skeleton checks for the gateway: probes and metrics.
 */
class GatewayApplicationIT extends GatewayTestBase {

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
