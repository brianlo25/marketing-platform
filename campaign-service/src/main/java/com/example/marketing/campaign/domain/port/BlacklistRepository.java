package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.participation.BlacklistEntry;
import com.example.marketing.campaign.domain.participation.BlacklistEntry.BlacklistType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence of the blacklist (docs/design/02-erd.md section 1.7).
 */
public interface BlacklistRepository {

    /**
     * Inserts, or updates reason and expiry of the existing {@code (type, value)} entry.
     */
    BlacklistEntry upsert(BlacklistEntry entry);

    Optional<BlacklistEntry> findById(long id);

    boolean delete(long id);

    List<BlacklistEntry> search(BlacklistType type, String value, int offset, int limit);

    int count(BlacklistType type, String value);

    List<BlacklistEntry> findActive(BlacklistType type, Instant now);
}
