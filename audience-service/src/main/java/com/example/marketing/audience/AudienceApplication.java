package com.example.marketing.audience;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Audience module: tags, rule trees, snapshots, dynamic matching.
 */
@SpringBootApplication
public class AudienceApplication {

    public static void main(String[] args) {
        // All timestamps are handled in UTC; the business day is derived via BusinessClock (Asia/Taipei).
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(AudienceApplication.class, args);
    }
}
