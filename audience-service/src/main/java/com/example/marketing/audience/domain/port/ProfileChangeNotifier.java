package com.example.marketing.audience.domain.port;

import java.util.Collection;

/**
 * Announces that the data of some users changed, so the {@code mkt_user_profile} read model is refreshed
 * (ADR-0008). Must be called inside the transaction that made the change: the notice commits with it (outbox).
 */
public interface ProfileChangeNotifier {

    void changed(Collection<Long> userIds);
}
