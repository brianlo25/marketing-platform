package com.example.marketing.audience.domain.port;

import com.example.marketing.audience.domain.audience.AudienceVersion;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Caches of the matching path (docs/design/05-redis-keys.md section 2). Failures of the cache never fail a
 * request: implementations fall back to the loader.
 */
public interface AudienceCaches {

    /**
     * Immutable rule versions (1 hour).
     */
    Optional<AudienceVersion> version(long audienceId, int versionNo, Supplier<Optional<AudienceVersion>> loader);

    /**
     * Cached match results (60 seconds) of the given users.
     *
     * @param ref {@code v{versionNo}} or {@code s{snapshotId}}
     * @return results found in the cache
     */
    Map<Long, Boolean> matches(long audienceId, String ref, Set<Long> userIds);

    void putMatches(long audienceId, String ref, Map<Long, Boolean> results);
}
