package com.example.marketing.audience.infrastructure.es;

import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.profile.UserProfileRepository;
import com.example.marketing.common.es.EsRebuildSource;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Full rebuild source of {@code mkt_user_profile} (PRD AUD-016): every known user in user id order.
 */
@Component
public class UserProfileRebuildSource implements EsRebuildSource {

    private final UserProfileRepository profiles;
    private final UserProfileDocuments documents;
    private final Clock clock;

    public UserProfileRebuildSource(UserProfileRepository profiles, UserProfileDocuments documents, Clock clock) {
        this.profiles = profiles;
        this.documents = documents;
        this.clock = clock;
    }

    @Override
    public String alias() {
        return UserProfileDocuments.ALIAS;
    }

    @Override
    public Page page(Long after, int size) {
        Instant readAt = clock.instant();
        List<UserProfile> page = profiles.findPage(after == null ? 0 : after, size, null);
        Long next = page.size() < size ? null : page.get(page.size() - 1).userId();
        return new Page(documents.build(page, readAt), next);
    }
}
