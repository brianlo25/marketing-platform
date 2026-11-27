package com.example.marketing.reach.infrastructure.mq;

import com.example.marketing.api.mq.MqTopics;
import com.example.marketing.api.reach.ReachRecordChangedEvent;
import com.example.marketing.api.reach.ShardDispatchEvent;
import com.example.marketing.common.outbox.OutboxWriter;
import com.example.marketing.reach.domain.port.ReachOutbox;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * {@link ReachOutbox} through the transactional outbox (ADR-0001).
 */
@Component
public class OutboxReachOutbox implements ReachOutbox {

    private final OutboxWriter outbox;

    public OutboxReachOutbox(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    @Override
    public void shard(long taskId, long executionId, int shardNo, List<Long> userIds) {
        ShardDispatchEvent event = new ShardDispatchEvent(taskId, executionId, shardNo, List.copyOf(userIds));
        outbox.append(MqTopics.REACH_DISPATCH, ShardDispatchEvent.TAG, event.key(), "REACH_SHARD", event);
    }

    @Override
    public void recordsChanged(Collection<Long> messageIds) {
        List<Long> ids = new ArrayList<>(new LinkedHashSet<>(messageIds));
        for (int from = 0; from < ids.size(); from += ReachRecordChangedEvent.MAX_MESSAGES) {
            List<Long> chunk = List.copyOf(ids.subList(from,
                    Math.min(ids.size(), from + ReachRecordChangedEvent.MAX_MESSAGES)));
            outbox.append(MqTopics.REACH_RECORD_CHANGED, ReachRecordChangedEvent.TAG,
                    "M:" + chunk.get(0) + ":" + chunk.size(), "REACH_RECORD_CHANGED",
                    new ReachRecordChangedEvent(chunk));
        }
    }
}
