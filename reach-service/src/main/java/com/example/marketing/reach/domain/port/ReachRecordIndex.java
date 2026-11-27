package com.example.marketing.reach.domain.port;

import java.util.Collection;

/**
 * The {@code mkt_reach_record} read model (docs/design/06-es-index.md section 2).
 */
public interface ReachRecordIndex {

    /**
     * Reads the messages from MySQL and writes their documents (external versioning; repeatable).
     *
     * @return documents written
     */
    int index(Collection<Long> messageIds);
}
