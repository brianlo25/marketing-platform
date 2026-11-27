package com.example.marketing.audience.infrastructure.remote;

import com.example.marketing.api.user.MockUserInternalClient;
import com.example.marketing.api.user.UserProfileEvent;
import com.example.marketing.audience.domain.profile.MemberLevel;
import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.sync.UserSource;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.CursorPage;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * {@link UserSource} over mock-service {@code GET /internal/v1/users} (timeouts 1 s / 3 s, see application.yml).
 * Failures propagate; the sync job retries the page and keeps its cursor.
 */
@Component
public class FeignUserSource implements UserSource {

    private final MockUserInternalClient client;

    public FeignUserSource(MockUserInternalClient client) {
        this.client = client;
    }

    @Override
    public Page fetch(long afterUserId, int size) {
        ApiResponse<CursorPage<UserProfileEvent>> response = client.list(
                afterUserId == 0 ? null : Long.toString(afterUserId), size);
        if (response == null || response.code() != 0 || response.data() == null) {
            throw new IllegalStateException("Unexpected user list response " + response);
        }
        CursorPage<UserProfileEvent> page = response.data();
        List<UserProfile> users = page.items().stream().map(FeignUserSource::toProfile).toList();
        return new Page(users, page.nextCursor() == null ? null : Long.parseLong(page.nextCursor()));
    }

    private static UserProfile toProfile(UserProfileEvent user) {
        return new UserProfile(user.userId(), MemberLevel.valueOf(user.memberLevel()),
                user.gender() == null ? "U" : user.gender(), user.birthDate(), user.city(),
                user.registerAt().truncatedTo(ChronoUnit.MILLIS), 0,
                user.updatedAt().truncatedTo(ChronoUnit.MILLIS));
    }
}
