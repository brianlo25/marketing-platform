package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/SubscriptionMapper.xml}.
 */
@Mapper
public interface SubscriptionMapper {

    int upsert(@Param("id") long id, @Param("userId") long userId, @Param("channel") Channel channel,
               @Param("subscribed") boolean subscribed, @Param("now") Instant now);

    List<Channel> unsubscribedChannels(@Param("userId") long userId);

    List<Long> unsubscribedUsers(@Param("userIds") Collection<Long> userIds, @Param("channel") Channel channel);
}
