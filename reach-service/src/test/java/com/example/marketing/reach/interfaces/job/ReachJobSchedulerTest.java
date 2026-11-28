package com.example.marketing.reach.interfaces.job;

import com.example.marketing.common.test.ScheduledJobs;
import org.junit.jupiter.api.Test;

class ReachJobSchedulerTest {

    @Test
    void everyScheduleParses() {
        ScheduledJobs.assertStarts(ReachJobScheduler.class);
    }
}
