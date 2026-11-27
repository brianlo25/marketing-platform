package com.example.marketing.reach;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Reach module: templates, tasks, frequency control, channel dispatch, receipts.
 */
@SpringBootApplication
public class ReachApplication {

    public static void main(String[] args) {
        // All timestamps are handled in UTC; the business day is derived via BusinessClock (Asia/Taipei).
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(ReachApplication.class, args);
    }
}
