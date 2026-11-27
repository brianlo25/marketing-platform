package com.example.marketing.reach.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpMethod;

/**
 * Global reach settings for tests (shared by every test of the module).
 */
public final class ReachSettings {

    private ReachSettings() {
    }

    /** An empty window: quiet hours never apply. */
    public static void quietHoursOff(Api api) {
        quietHours(api, "00:00", "00:00", List.of(), 0);
    }

    public static void quietHours(Api api, String start, String end, List<String> channels, int jitterMinutes) {
        Api.Response response = api.admin(HttpMethod.PUT, "/api/v1/admin/reach-settings/quiet-hours", "ADMIN",
                Map.of("start", start, "end", end, "channels", channels, "deferJitterMinutes", jitterMinutes));
        assertThat(response.code()).as(response.toString()).isZero();
    }

    public static void frequencyCap(Api api, int global, int push, int sms, int email, int inApp) {
        Api.Response response = api.admin(HttpMethod.PUT, "/api/v1/admin/reach-settings/frequency-cap", "ADMIN",
                Map.of("global", global, "channels", Map.of("APP_PUSH", push, "SMS", sms, "EMAIL", email,
                        "IN_APP", inApp)));
        assertThat(response.code()).as(response.toString()).isZero();
    }
}
