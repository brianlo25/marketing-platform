package com.example.marketing.audience.infrastructure.mq;

import com.example.marketing.api.audience.UserProfileChangedEvent;
import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.audience.domain.port.ProfileChangeNotifier;
import com.example.marketing.common.outbox.OutboxWriter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * {@code MKT_AUDIENCE_PROFILE_CHANGED} through the outbox (ADR-0008): one event per at most 500 users, written in
 * the caller's transaction.
 */
@Component
public class OutboxProfileChangeNotifier implements ProfileChangeNotifier {

    static final String TAG = "PROFILE";
    static final String EVENT_TYPE = "USER_PROFILE_CHANGED";

    private final OutboxWriter outbox;

    public OutboxProfileChangeNotifier(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Override
    public void changed(Collection<Long> userIds) {
        List<Long> ids = new ArrayList<>(new LinkedHashSet<>(userIds));
        for (int from = 0; from < ids.size(); from += UserProfileChangedEvent.MAX_USERS) {
            List<Long> chunk = List.copyOf(ids.subList(from, Math.min(ids.size(), from + UserProfileChangedEvent.MAX_USERS)));
            outbox.append(MqTopics.AUDIENCE_PROFILE_CHANGED, TAG, "U:" + chunk.get(0) + ":" + chunk.size(), EVENT_TYPE,
                    new UserProfileChangedEvent(chunk));
        }
    }
}
