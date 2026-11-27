package com.example.marketing.gateway;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Edge service: routes {@code /api/v1/admin/**} and {@code /api/v1/app/**} to the business services.
 * Routes, JWT authentication and rate limiting are added in M6.
 */
@SpringBootApplication
public class GatewayApplication {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(GatewayApplication.class, args);
    }
}
