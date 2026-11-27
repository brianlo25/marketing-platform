package com.example.marketing.reach.domain.setting;

import java.time.Instant;
import java.util.Optional;

/**
 * Global reach settings stored as JSON by key ({@code reach_setting}).
 */
public interface SettingRepository {

    String CHANNEL_RATE_LIMIT = "channel_rate_limit";
    String FREQUENCY_CAP = "frequency_cap";
    String QUIET_HOURS = "quiet_hours";

    Optional<String> find(String key);

    void save(String key, String json, String updatedBy, Instant now);
}
