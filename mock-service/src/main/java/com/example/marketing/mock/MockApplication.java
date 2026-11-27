package com.example.marketing.mock;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Simulates external systems for local development and demos: member data, behaviour events, orders,
 * channel providers (APP_PUSH / SMS / EMAIL) and development JWTs.
 */
@SpringBootApplication
public class MockApplication {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(MockApplication.class, args);
    }
}
