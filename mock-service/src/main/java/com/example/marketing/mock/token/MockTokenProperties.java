package com.example.marketing.mock.token;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * {@code mkt.mock.tokens}: the issuers and HS256 keys of the gateway (environment variables, never in git).
 */
@Validated
@ConfigurationProperties("mkt.mock.tokens")
public record MockTokenProperties(boolean enabled, @Valid @NotNull Issuer admin, @Valid @NotNull Issuer app) {

    public record Issuer(@NotBlank String issuer, @NotBlank @Size(min = 32) String secret) {
    }
}
