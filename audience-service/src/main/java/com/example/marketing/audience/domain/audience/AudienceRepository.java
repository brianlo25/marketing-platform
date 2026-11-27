package com.example.marketing.audience.domain.audience;

import java.util.List;
import java.util.Optional;

/**
 * Persistence of audiences and their versions.
 */
public interface AudienceRepository {

    /**
     * @return non-deleted audience
     */
    Optional<Audience> findById(long id);

    void insert(Audience audience);

    /**
     * Conditional on {@code expectedVersion}; increments the row version.
     *
     * @return {@code false} on a version conflict
     */
    boolean update(Audience audience, int expectedVersion);

    List<Audience> search(AudienceQuery query, int offset, int limit);

    int count(AudienceQuery query);

    void insertVersion(AudienceVersion version);

    Optional<AudienceVersion> findVersion(long audienceId, int versionNo);

    List<AudienceVersion> listVersions(long audienceId);

    /**
     * Admin list filters; {@code null} means no filter.
     */
    record AudienceQuery(AudienceType type, AudienceStatus status, String keyword) {
    }
}
