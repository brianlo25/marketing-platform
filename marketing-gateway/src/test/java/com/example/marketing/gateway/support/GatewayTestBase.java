package com.example.marketing.gateway.support;

import com.example.marketing.common.test.Containers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;

/**
 * Gateway tests: Redis for the rate limits and one echo server per downstream service, which answers with the
 * service name, the path it received and the request headers.
 */
// Metrics export and tracing are off in tests by default; the gateway tests check both.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class GatewayTestBase {

    /** Test-only keys. */
    protected static final String ADMIN_SECRET = "gateway-test-admin-key-0123456789abcdef";
    protected static final String APP_SECRET = "gateway-test-app-key-0123456789abcdefgh";

    @ServiceConnection(name = "redis")
    protected static final GenericContainer<?> REDIS = Containers.redis();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, HttpServer> SERVICES = new LinkedHashMap<>();

    static {
        REDIS.start();
        for (String service : new String[]{"campaign-service", "audience-service", "reach-service", "mock-service"}) {
            SERVICES.put(service, echo(service));
        }
    }

    @DynamicPropertySource
    static void gateway(DynamicPropertyRegistry registry) {
        SERVICES.forEach((service, server) -> registry.add(
                "spring.cloud.discovery.client.simple.instances." + service + "[0].uri",
                () -> "http://localhost:" + server.getAddress().getPort()));
        registry.add("mkt.gateway.jwt.admin.secret", () -> ADMIN_SECRET);
        registry.add("mkt.gateway.jwt.app.secret", () -> APP_SECRET);
        registry.add("mkt.gateway.mock-routes", () -> "true");
        registry.add("mkt.gateway.trust-forwarded-for", () -> "true");
    }

    protected static String adminToken(String adminId, String role) {
        return token(ADMIN_SECRET, "mkt-admin", adminId, Map.of("role", role), Duration.ofMinutes(10));
    }

    protected static String appToken(long userId, String deviceId) {
        return token(APP_SECRET, "mkt-app", Long.toString(userId),
                deviceId == null ? Map.of() : Map.of("did", deviceId), Duration.ofMinutes(10));
    }

    protected static String token(String secret, String issuer, String subject, Map<String, Object> claims,
                                  Duration ttl) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder().issuer(issuer).subject(subject)
                .issueTime(Date.from(now.minusSeconds(5))).expirationTime(Date.from(now.plus(ttl)));
        claims.forEach(builder::claim);
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), builder.build());
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer echo(String service) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.setExecutor(Executors.newFixedThreadPool(8));
            server.createContext("/", exchange -> reply(exchange, service));
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(HttpExchange exchange, String service) throws IOException {
        exchange.getRequestBody().readAllBytes();
        Map<String, String> headers = new TreeMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(),
                String.join(",", values)));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("service", service);
        data.put("path", exchange.getRequestURI().getRawPath());
        data.put("query", exchange.getRequestURI().getRawQuery());
        data.put("headers", headers);
        byte[] body = JSON.writeValueAsBytes(Map.of("code", 0, "message", "OK", "data", data));
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
