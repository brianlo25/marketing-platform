package com.example.marketing.campaign;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Campaign module: campaigns, participation, rewards, coupons.
 */
@SpringBootApplication
public class CampaignApplication {

    public static void main(String[] args) {
        // All timestamps are handled in UTC; the business day is derived via BusinessClock (Asia/Taipei).
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(CampaignApplication.class, args);
    }
}
