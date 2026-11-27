package com.example.marketing.audience.application;

import com.example.marketing.api.user.UserProfileEvent;
import com.example.marketing.audience.domain.port.ProfileChangeNotifier;
import com.example.marketing.audience.domain.profile.MemberLevel;
import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.profile.UserProfileReader;
import com.example.marketing.audience.domain.profile.UserProfileRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps the profile copy in sync with {@code USER_REGISTERED} / {@code USER_PROFILE_UPDATED} (PRD AUD-002, the
 * event part). Idempotent and order-safe: an event older than the stored data changes nothing.
 */
@Service
public class UserProfileSyncService {

    private final UserProfileRepository repository;
    private final UserProfileReader reader;
    private final ProfileChangeNotifier changes;
    private final TransactionTemplate tx;
    private final Clock clock;

    public UserProfileSyncService(UserProfileRepository repository, UserProfileReader reader,
                                  ProfileChangeNotifier changes, TransactionTemplate tx, Clock clock) {
        this.repository = repository;
        this.reader = reader;
        this.changes = changes;
        this.tx = tx;
        this.clock = clock;
    }

    public void registered(UserProfileEvent event, Instant occurredAt) {
        Instant sourceTime = sourceTime(event, occurredAt);
        tx.executeWithoutResult(status -> {
            repository.upsertRegistered(new UserProfile(event.userId(), MemberLevel.valueOf(event.memberLevel()),
                    event.gender() == null ? "U" : event.gender(), event.birthDate(), event.city(),
                    event.registerAt(), 0, sourceTime), now());
            changes.changed(List.of(event.userId()));
        });
        reader.evict(event.userId());
    }

    public void updated(UserProfileEvent event, Instant occurredAt) {
        tx.executeWithoutResult(status -> {
            repository.applyChanges(event.userId(),
                    event.memberLevel() == null ? null : MemberLevel.valueOf(event.memberLevel()), event.gender(),
                    event.birthDate(), event.city(), sourceTime(event, occurredAt), now());
            changes.changed(List.of(event.userId()));
        });
        reader.evict(event.userId());
    }

    private static Instant sourceTime(UserProfileEvent event, Instant occurredAt) {
        Instant time = event.updatedAt() != null ? event.updatedAt() : occurredAt;
        return time.truncatedTo(ChronoUnit.MILLIS);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
