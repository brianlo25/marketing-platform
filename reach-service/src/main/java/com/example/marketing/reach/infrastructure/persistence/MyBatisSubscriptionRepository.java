package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.reach.domain.message.SubscriptionRepository;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link SubscriptionRepository}.
 */
@Repository
public class MyBatisSubscriptionRepository implements SubscriptionRepository {

    private final SubscriptionMapper mapper;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public MyBatisSubscriptionRepository(SubscriptionMapper mapper, IdGenerator idGenerator, Clock clock) {
        this.mapper = mapper;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Override
    public void save(long userId, Channel channel, boolean subscribed) {
        mapper.upsert(idGenerator.nextId(), userId, channel, subscribed,
                clock.instant().truncatedTo(ChronoUnit.MILLIS));
    }

    @Override
    public Set<Channel> unsubscribedChannels(long userId) {
        Set<Channel> channels = EnumSet.noneOf(Channel.class);
        channels.addAll(mapper.unsubscribedChannels(userId));
        return channels;
    }

    @Override
    public Set<Long> unsubscribedUsers(Collection<Long> userIds, Channel channel) {
        return userIds.isEmpty() ? Set.of() : new HashSet<>(mapper.unsubscribedUsers(userIds, channel));
    }
}
