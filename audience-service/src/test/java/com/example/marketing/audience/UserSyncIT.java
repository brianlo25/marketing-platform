package com.example.marketing.audience;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.marketing.audience.application.UserSyncService;
import com.example.marketing.audience.support.Api;
import com.example.marketing.audience.support.Api.Response;
import com.example.marketing.audience.support.IntegrationTestBase;
import com.example.marketing.audience.support.MockUserStub;
import com.example.marketing.audience.support.MockUserStub.User;
import com.example.marketing.audience.support.TestUsers;
import com.example.marketing.audience.support.TestUsers.Profile;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Full user sync from the member system (PRD AUD-002 full part).
 */
class UserSyncIT extends IntegrationTestBase {

    @Autowired
    private TestRestTemplate rest;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private UserSyncService sync;

    @Test
    void copiesEveryUserPageByPageAndKeepsNewerData() {
        Api api = new Api(rest);
        long base = TestUsers.newRange();
        Instant updated = Instant.now().minus(Duration.ofHours(1));
        List<User> users = new ArrayList<>();
        for (int i = 0; i < 1203; i++) {
            users.add(new User(base + i, i % 2 == 0 ? "GOLD" : "NORMAL", "新竹市",
                    Instant.now().minus(Duration.ofDays(i % 60)).toString(), updated.toString()));
        }
        MockUserStub.serve(users);
        MockUserStub.failNext(2);
        // already copied from a newer event: the sync must not roll it back
        TestUsers.insertProfiles(jdbc, List.of(new Profile(base, "PLATINUM", "台北市", null,
                Instant.now().minus(Duration.ofDays(1)), 0)));

        Response started = api.admin(HttpMethod.POST, "/api/v1/admin/users/sync", "ADMIN", null);
        assertThat(started.<String>read("$.data.status")).isEqualTo("PENDING");
        assertThat(api.admin(HttpMethod.POST, "/api/v1/admin/users/sync", "ADMIN", null).code())
                .as("one job at a time").isEqualTo(20040);
        assertThat(api.operator(HttpMethod.POST, "/api/v1/admin/users/sync", null).status()).isEqualTo(403);

        sync.runOnce();

        String jobId = started.read("$.data.id");
        Response job = api.admin(HttpMethod.GET, "/api/v1/admin/users/sync/" + jobId, "ADMIN", null);
        assertThat(job.<String>read("$.data.status")).as(job.toString()).isEqualTo("COMPLETED");
        assertThat(job.<Integer>read("$.data.syncedCount")).isEqualTo(1203);
        assertThat(job.<String>read("$.data.cursor")).isEqualTo(Long.toString(base + 1202));
        assertThat(MockUserStub.calls()).as("3 pages plus 2 retried failures").isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_profile WHERE user_id BETWEEN ? AND ?",
                Integer.class, base, base + 1202)).isEqualTo(1203);
        assertThat(jdbc.queryForObject("SELECT member_level FROM user_profile WHERE user_id = ?", String.class,
                base)).isEqualTo("PLATINUM");
        assertThat(jdbc.queryForObject("SELECT member_level FROM user_profile WHERE user_id = ?", String.class,
                base + 2)).isEqualTo("GOLD");

        // the next job can start once this one finished
        assertThat(api.admin(HttpMethod.POST, "/api/v1/admin/users/sync", "ADMIN", null).status()).isEqualTo(200);
        MockUserStub.failNext(10);
        sync.runOnce();
        assertThat(jdbc.queryForObject("SELECT status FROM user_sync_job ORDER BY created_at DESC, id DESC LIMIT 1",
                String.class)).as("three failed attempts fail the job").isEqualTo("FAILED");
    }
}
