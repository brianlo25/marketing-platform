package com.example.marketing.mock.token;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.security.Role;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Development tokens for the gateway (PRD PLT-006, ADR-0006): admin and app JWTs signed with the gateway keys.
 * Exists only when {@code mkt.mock.tokens.enabled=true} (the {@code local} profile).
 */
@Tag(name = "Mock: development tokens")
@RestController
@RequestMapping("/mock/v1/tokens")
@ConditionalOnProperty(name = "mkt.mock.tokens.enabled", havingValue = "true")
@EnableConfigurationProperties(MockTokenProperties.class)
public class MockTokenController {

    static final int DEFAULT_TTL_MINUTES = 60;
    static final int MAX_TTL_MINUTES = 1440;

    private final MockTokenProperties properties;
    private final JwtEncoder adminEncoder;
    private final JwtEncoder appEncoder;
    private final Clock clock;

    public MockTokenController(MockTokenProperties properties, Clock clock) {
        this.properties = properties;
        this.adminEncoder = encoder(properties.admin().secret());
        this.appEncoder = encoder(properties.app().secret());
        this.clock = clock;
    }

    @Operation(summary = "Admin token", description = "sub = adminId, role = OPERATOR / APPROVER / ADMIN")
    @PostMapping("/admin")
    public ApiResponse<Token> admin(@Valid @RequestBody AdminTokenRequest request) {
        Role role = Role.parse(request.role());
        if (role == null) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "role must be OPERATOR, APPROVER or ADMIN");
        }
        return ApiResponse.ok(issue(adminEncoder, properties.admin().issuer(), request.adminId(),
                request.ttlMinutes(), claims -> claims.claim("role", role.name())));
    }

    @Operation(summary = "App token", description = "sub = userId, did = deviceId (optional)")
    @PostMapping("/app")
    public ApiResponse<Token> app(@Valid @RequestBody AppTokenRequest request) {
        return ApiResponse.ok(issue(appEncoder, properties.app().issuer(), Long.toString(request.userId()),
                request.ttlMinutes(), claims -> {
                    if (request.deviceId() != null && !request.deviceId().isBlank()) {
                        claims.claim("did", request.deviceId());
                    }
                }));
    }

    private Token issue(JwtEncoder encoder, String issuer, String subject, Integer ttlMinutes,
                        java.util.function.Consumer<JwtClaimsSet.Builder> extra) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = now.plus(Duration.ofMinutes(ttlMinutes == null ? DEFAULT_TTL_MINUTES : ttlMinutes));
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().issuer(issuer).subject(subject).issuedAt(now)
                .expiresAt(expiresAt).id(UUID.randomUUID().toString());
        extra.accept(claims);
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                claims.build())).getTokenValue();
        return new Token(token, "Bearer", expiresAt);
    }

    private static JwtEncoder encoder(String secret) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),
                "HmacSHA256")));
    }

    public record AdminTokenRequest(@NotBlank @Size(max = 64) String adminId, @NotBlank String role,
                                    @Min(1) @Max(MAX_TTL_MINUTES) Integer ttlMinutes) {
    }

    public record AppTokenRequest(@NotNull @Positive Long userId, @Size(max = 64) String deviceId,
                                  @Min(1) @Max(MAX_TTL_MINUTES) Integer ttlMinutes) {
    }

    public record Token(String token, String tokenType, Instant expiresAt) {
    }
}
