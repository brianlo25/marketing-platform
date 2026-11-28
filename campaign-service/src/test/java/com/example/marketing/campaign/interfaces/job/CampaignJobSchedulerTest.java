package com.example.marketing.campaign.interfaces.job;

import com.example.marketing.common.test.ScheduledJobs;
import org.junit.jupiter.api.Test;

class CampaignJobSchedulerTest {

    @Test
    void everyScheduleParses() {
        ScheduledJobs.assertStarts(CampaignJobScheduler.class);
    }
}
