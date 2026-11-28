package com.example.marketing.audience.interfaces.job;

import com.example.marketing.common.test.ScheduledJobs;
import org.junit.jupiter.api.Test;

class AudienceJobSchedulerTest {

    @Test
    void everyScheduleParses() {
        ScheduledJobs.assertStarts(AudienceJobScheduler.class);
    }
}
