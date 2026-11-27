package com.example.marketing.audience.domain.port;

import java.util.Collection;

/**
 * The {@code mkt_user_profile} read model (docs/design/06-es-index.md section 1).
 */
public interface UserProfileIndex {

    /**
     * Reads the current data of the users from MySQL and writes their documents; users that no longer exist are
     * skipped. Safe to repeat and to run out of order (external versioning).
     *
     * @return documents written
     */
    int index(Collection<Long> userIds);
}
