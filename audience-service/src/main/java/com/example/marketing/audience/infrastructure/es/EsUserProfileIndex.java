package com.example.marketing.audience.infrastructure.es;

import com.example.marketing.audience.domain.port.UserProfileIndex;
import com.example.marketing.audience.domain.profile.UserProfileRepository;
import com.example.marketing.common.es.EsDocumentWriter;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import org.springframework.stereotype.Component;

/**
 * Writes {@code mkt_user_profile} documents read from MySQL (ADR-0008). The read time is taken before reading,
 * so a later sync of the same user always carries a higher version.
 */
@Component
public class EsUserProfileIndex implements UserProfileIndex {

    private final UserProfileRepository profiles;
    private final UserProfileDocuments documents;
    private final EsDocumentWriter writer;
    private final Clock clock;

    public EsUserProfileIndex(UserProfileRepository profiles, UserProfileDocuments documents, EsDocumentWriter writer,
                              Clock clock) {
        this.profiles = profiles;
        this.documents = documents;
        this.writer = writer;
        this.clock = clock;
    }

    @Override
    public int index(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return 0;
        }
        Instant readAt = clock.instant();
        var docs = documents.build(profiles.findByIds(userIds), readAt);
        writer.write(UserProfileDocuments.ALIAS, docs);
        return docs.size();
    }
}
