package com.example.marketing.mock.channel;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/ChannelMapper.xml}.
 */
@Mapper
public interface ChannelMapper {

    ChannelConfig findConfig(@Param("channel") String channel);

    int updateConfig(ChannelConfig config);

    /**
     * @return 0 when the provider already has the message ({@code uk_channel_message})
     */
    int insertIgnore(ChannelRecord record);

    ChannelRecord findRecord(@Param("channel") String channel, @Param("messageId") long messageId);

    int updateDelivery(@Param("id") long id, @Param("deliveryResult") String deliveryResult);

    List<ChannelRecord> findRecords(@Param("channel") String channel, @Param("messageId") Long messageId,
                                    @Param("limit") int limit);

    int countRecords(@Param("channel") String channel);
}
