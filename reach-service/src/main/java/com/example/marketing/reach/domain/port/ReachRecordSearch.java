package com.example.marketing.reach.domain.port;

import com.example.marketing.common.api.CursorPage;
import com.example.marketing.reach.domain.message.MessageStatus;
import com.example.marketing.reach.domain.message.ReachRecord;
import com.example.marketing.reach.domain.message.SkipReason;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;

/**
 * Multi-condition detail search on {@code mkt_reach_record} (PRD RCH-027), newest first, {@code search_after}
 * paging. Throws {@link SearchUnavailableException} when Elasticsearch cannot answer; callers fall back to MySQL.
 */
public interface ReachRecordSearch {

    int MAX_SIZE = 100;

    CursorPage<ReachRecord> search(Query query);

    /**
     * @param from   created at or after (inclusive)
     * @param to     created before (exclusive)
     * @param cursor opaque cursor from the previous page
     */
    record Query(Long taskId, Long userId, Channel channel, MessageStatus status, SkipReason skipReason,
                 Instant from, Instant to, String cursor, int size) {
    }

    class SearchUnavailableException extends RuntimeException {

        public SearchUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
