package com.example.marketing.reach.domain.port;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Short-lived caches (docs/design/05-redis-keys.md section 3). A cache failure falls back to the loader.
 */
public interface ReachCaches {

    /** Report JSON of a task, cached 30 seconds. */
    String report(long taskId, Supplier<String> loader);

    /** Setting JSON, cached 60 seconds. */
    Optional<String> setting(String key, Supplier<Optional<String>> loader);

    void evictSetting(String key);
}
