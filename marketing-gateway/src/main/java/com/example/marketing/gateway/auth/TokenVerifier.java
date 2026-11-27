package com.example.marketing.gateway.auth;

import com.example.marketing.common.security.Role;
import com.example.marketing.gateway.config.GatewayProperties;
import java.nio.charset.StandardCharsets;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import reactor.core.publisher.Mono;

/**
 * Verifies the two kinds of tokens (ADR-0006): admin and app tokens have their own HS256 key and issuer, so a
 * token of one kind never passes as the other. Checks the signature, {@code iss}, {@code exp} / {@code nbf} and the
 * claims the services need.
 */
public class TokenVerifier {

    public static final String ROLE_CLAIM = "role";
    public static final String DEVICE_CLAIM = "did";

    private final ReactiveJwtDecoder admin;
    private final ReactiveJwtDecoder app;

    public TokenVerifier(GatewayProperties.Jwt jwt) {
        this.admin = decoder(jwt.admin());
        this.app = decoder(jwt.app());
    }

    /**
     * @return the admin, or an error when the token is not a valid admin token
     */
    public Mono<Identity.Admin> admin(String token) {
        return Mono.defer(() -> admin.decode(token)).map(jwt -> {
            Role role = Role.parse(jwt.getClaimAsString(ROLE_CLAIM));
            String subject = jwt.getSubject();
            if (role == null || subject == null || subject.isBlank()) {
                throw new InvalidTokenException("admin token without sub or a valid role");
            }
            return new Identity.Admin(subject, role);
        });
    }

    /**
     * @return the user, or an error when the token is not a valid app token
     */
    public Mono<Identity.User> app(String token) {
        return Mono.defer(() -> app.decode(token))
                .map(jwt -> new Identity.User(userId(jwt), jwt.getClaimAsString(DEVICE_CLAIM)));
    }

    private static long userId(Jwt jwt) {
        try {
            long userId = Long.parseLong(jwt.getSubject());
            if (userId <= 0) {
                throw new InvalidTokenException("app token sub must be a positive user id");
            }
            return userId;
        } catch (NumberFormatException | NullPointerException e) {
            throw new InvalidTokenException("app token sub must be a user id");
        }
    }

    private static ReactiveJwtDecoder decoder(GatewayProperties.Issuer issuer) {
        SecretKey key = new SecretKeySpec(issuer.secret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withSecretKey(key)
                .macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer.issuer()));
        return decoder;
    }

    /** A token that verified but lacks what the services need. */
    public static class InvalidTokenException extends RuntimeException {

        public InvalidTokenException(String message) {
            super(message);
        }
    }
}
