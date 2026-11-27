package com.example.marketing.audience.domain.sync;

import com.example.marketing.audience.domain.profile.UserProfile;
import java.util.List;

/**
 * The member system's user list (mock-service {@code GET /internal/v1/users}), read in user id order.
 */
public interface UserSource {

    /**
     * @return users with id greater than {@code afterUserId}; {@code sourceUpdatedAt} is the member system's last
     *         change time
     */
    Page fetch(long afterUserId, int size);

    /**
     * @param nextCursor {@code null} on the last page
     */
    record Page(List<UserProfile> users, Long nextCursor) {
    }
}
