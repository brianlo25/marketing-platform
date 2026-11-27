package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.SkipReason;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/MessageMapper.xml}.
 */
@Mapper
public interface MessageMapper {

    int insertIgnore(@Param("messages") List<MessagePO> messages);

    MessagePO findById(@Param("id") long id);

    List<MessagePO> findByIds(@Param("ids") Collection<Long> ids);

    List<MessagePO> page(@Param("after") long after, @Param("limit") int limit);

    List<MessagePO> findPending(@Param("executionId") long executionId, @Param("userIds") Collection<Long> userIds);

    MessagePO findByDedupKey(@Param("dedupKey") String dedupKey);

    int markFreqCounted(@Param("id") long id, @Param("bizDate") java.time.LocalDate bizDate,
                        @Param("at") Instant at);

    int defer(@Param("id") long id, @Param("until") Instant until, @Param("at") Instant at);

    int resumeDeferred(@Param("id") long id, @Param("at") Instant at);

    int markDelivered(@Param("id") long id, @Param("at") Instant at);

    int markConverted(@Param("id") long id, @Param("at") Instant at);

    List<MessagePO> findOverdueDeferred(@Param("before") Instant before, @Param("limit") int limit);

    int claim(@Param("id") long id, @Param("now") Instant now, @Param("leaseUntil") Instant leaseUntil);

    int markSent(@Param("id") long id, @Param("providerMsgId") String providerMsgId, @Param("at") Instant at);

    int markFailed(@Param("id") long id, @Param("reason") String reason, @Param("at") Instant at);

    int skip(@Param("id") long id, @Param("reason") SkipReason reason, @Param("at") Instant at);

    int scheduleRetry(@Param("id") long id, @Param("expectedRetryCount") int expectedRetryCount,
                      @Param("retryCount") int retryCount, @Param("nextRetryAt") Instant nextRetryAt,
                      @Param("at") Instant at);

    int applyReceipt(@Param("id") long id, @Param("status") MessageStatus status, @Param("rank") int rank,
                     @Param("at") Instant at, @Param("failReason") String failReason);

    int markRead(@Param("id") long id, @Param("userId") long userId, @Param("at") Instant at);

    List<Long> openIds(@Param("taskId") long taskId, @Param("limit") int limit);

    int cancel(@Param("ids") Collection<Long> ids, @Param("at") Instant at);

    List<Long> usersOf(@Param("executionId") long executionId, @Param("userIds") Collection<Long> userIds);

    List<Long> idsOf(@Param("executionId") long executionId, @Param("userIds") Collection<Long> userIds);

    List<MessagePO> findOverdueRetries(@Param("before") Instant before, @Param("limit") int limit);

    List<StatusCountPO> countByTask(@Param("taskId") long taskId);

    List<java.util.Map<String, Object>> summary(@Param("taskId") long taskId,
                                                @Param("channel") com.example.marketing.reach.domain.template.Channel channel,
                                                @Param("day") boolean day);

    List<MessagePO> searchByTask(@Param("taskId") long taskId, @Param("status") MessageStatus status,
                                 @Param("skipReason") SkipReason skipReason, @Param("userId") Long userId,
                                 @Param("cursor") Long cursor, @Param("limit") int limit);

    List<MessagePO> inbox(@Param("userId") long userId, @Param("cursor") Long cursor, @Param("limit") int limit);

    Long findOwner(@Param("id") long id);
}
