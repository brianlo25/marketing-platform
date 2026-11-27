package com.example.marketing.mock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.mock.support.IntegrationTestBase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Development tokens (PRD PLT-006): admin and app tokens with the gateway claims, each signed with its own key.
 */
class MockTokenIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void adminTokensCarryTheRoleAndTheAdminIssuer() throws Exception {
        JsonNode response = post("/mock/v1/tokens/admin", Map.of("adminId", "alice", "role", "APPROVER",
                "ttlMinutes", 30));
        assertThat(response.path("code").asInt()).as(response.toString()).isZero();
        Jwt jwt = decoder(ADMIN_SECRET).decode(response.path("data").path("token").asText());
        assertThat(jwt.getSubject()).isEqualTo("alice");
        assertThat(jwt.getClaimAsString("role")).isEqualTo("APPROVER");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("mkt-admin");
        assertThat(Duration.between(Instant.now(), jwt.getExpiresAt()).toMinutes()).isBetween(28L, 30L);
        assertThatThrownBy(() -> decoder(APP_SECRET).decode(response.path("data").path("token").asText()))
                .as("the app key does not verify admin tokens").isInstanceOf(JwtException.class);

        assertThat(post("/mock/v1/tokens/admin", Map.of("adminId", "alice", "role", "ROOT")).path("code").asInt())
                .isEqualTo(90000);
        assertThat(post("/mock/v1/tokens/admin", Map.of("adminId", "alice", "role", "ADMIN", "ttlMinutes", 5000))
                .path("code").asInt()).as("at most one day").isEqualTo(90000);
    }

    @Test
    void appTokensCarryTheUserAndDevice() throws Exception {
        JsonNode response = post("/mock/v1/tokens/app", Map.of("userId", "123456", "deviceId", "dev-1"));
        assertThat(response.path("code").asInt()).as(response.toString()).isZero();
        Jwt jwt = decoder(APP_SECRET).decode(response.path("data").path("token").asText());
        assertThat(jwt.getSubject()).isEqualTo("123456");
        assertThat(jwt.getClaimAsString("did")).isEqualTo("dev-1");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo("mkt-app");
        assertThat(Duration.between(Instant.now(), jwt.getExpiresAt()).toMinutes()).as("default 60 minutes")
                .isBetween(58L, 60L);
        assertThat(post("/mock/v1/tokens/app", Map.of("userId", "-1")).path("code").asInt()).isEqualTo(90000);
    }

    private JsonNode post(String path, Object body) throws Exception {
        return objectMapper.readTree(rest.postForEntity(path, body, String.class).getBody());
    }

    private static JwtDecoder decoder(String secret) {
        return NimbusJwtDecoder.withSecretKey(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),
                "HmacSHA256")).macAlgorithm(MacAlgorithm.HS256).build();
    }
}
