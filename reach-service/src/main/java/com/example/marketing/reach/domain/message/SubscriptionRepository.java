package com.example.marketing.reach.domain.message;

import com.example.marketing.reach.domain.template.Channel;
import java.util.Collection;
import java.util.Set;

/**
 * Marketing subscription per user and channel (PRD RCH-020); no row means subscribed.
 */
public interface SubscriptionRepository {

    void save(long userId, Channel channel, boolean subscribed);

    Set<Channel> unsubscribedChannels(long userId);

    /** Users among {@code userIds} who unsubscribed from {@code channel}. */
    Set<Long> unsubscribedUsers(Collection<Long> userIds, Channel channel);
}
