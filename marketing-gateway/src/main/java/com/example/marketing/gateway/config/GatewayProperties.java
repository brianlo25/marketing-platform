package com.example.marketing.gateway.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Gateway settings ({@code mkt.gateway}; docs/design/01-architecture.md section 6). JWT secrets come from the
 * environment ({@code MKT_JWT_ADMIN_SECRET}, {@code MKT_JWT_APP_SECRET}; K8s Secret).
 *
 * @param mockRoutes route {@code /mock/**} to mock-service (local only, PRD PLT-003)
 * @param trustForwardedFor take the client IP from the first {@code X-Forwarded-For} entry (behind the ingress)
 */
@Validated
@ConfigurationProperties("mkt.gateway")
public record GatewayProperties(@Valid @NotNull Jwt jwt, boolean mockRoutes, boolean trustForwardedFor,
                                @Valid List<RateLimit> rateLimits) {

    public GatewayProperties {
        rateLimits = rateLimits == null ? List.of() : List.copyOf(rateLimits);
    }

    public record Jwt(@Valid @NotNull Issuer admin, @Valid @NotNull Issuer app) {
    }

    /**
     * @param secret HS256 key, at least 32 bytes (256 bits)
     */
    public record Issuer(@NotBlank String issuer, @NotBlank @Size(min = 32) String secret) {
    }

    /**
     * A fixed-window limit of {@code permitsPerSecond} requests per key value (PRD PLT-005, CMP-402).
     *
     * @param paths   path patterns ({@code *} one segment, {@code **} any)
     * @param methods HTTP methods; empty means all
     */
    public record RateLimit(@NotBlank String name, @NotEmpty List<String> paths, Set<String> methods,
                            @NotNull KeyType key, @Min(1) int permitsPerSecond) {

        public RateLimit {
            methods = methods == null ? Set.of() : Set.copyOf(methods);
        }
    }

    public enum KeyType {
        /** The client IP; checked before authentication. */
        IP,
        /** The app user ({@code sub} of the app token). */
        USER,
        /** The admin ({@code sub} of the admin token). */
        ADMIN
    }
}
