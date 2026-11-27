package com.example.marketing.audience.domain.profile;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

/**
 * Persistence of user profiles. Writes are guarded by {@code source_updated_at}, so out-of-order events cannot
 * overwrite newer data (docs/design/04-mq.md section 5).
 */
public interface UserProfileRepository {

    Optional<UserProfile> findById(long userId);

    /**
     * Inserts the profile, or replaces it when the event is newer than the stored data.
     *
     * @return whether a row was written
     */
    boolean upsertRegistered(UserProfile profile, Instant now);

    /**
     * Applies only the non-null fields, when the event is newer than the stored data.
     *
     * @return whether a row was changed
     */
    boolean applyChanges(long userId, MemberLevel memberLevel, String gender, LocalDate birthDate, String city,
                         Instant sourceUpdatedAt, Instant now);
}
