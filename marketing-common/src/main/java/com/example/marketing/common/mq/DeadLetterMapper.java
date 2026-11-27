package com.example.marketing.common.mq;

import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * MyBatis mapper for {@code mq_dead_letter} and {@code mq_consume_record}; SQL in
 * {@code resources/mapper/common/DeadLetterMapper.xml}.
 */
public interface DeadLetterMapper {

    int insert(DeadLetter deadLetter);

    DeadLetter findById(@Param("id") long id);

    List<DeadLetter> search(@Param("q") DeadLetterQuery query, @Param("offset") int offset,
                            @Param("limit") int limit);

    int count(@Param("q") DeadLetterQuery query);

    int markHandled(@Param("id") long id, @Param("status") DeadLetterStatus status, @Param("by") String by,
                    @Param("at") Instant at);

    /**
     * Inserts a consume record; a duplicate {@code (consumer_group, msg_key)} raises a duplicate-key error.
     */
    int insertConsumeRecord(@Param("id") long id, @Param("group") String consumerGroup, @Param("key") String key,
                            @Param("at") Instant at);
}
