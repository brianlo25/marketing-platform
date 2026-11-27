package com.example.marketing.common.es;

import java.util.List;

/**
 * Reads the documents of one index from MySQL for a full rebuild, in ascending primary key order. Each service
 * provides one bean per index.
 */
public interface EsRebuildSource {

    /** Alias this source rebuilds. */
    String alias();

    /**
     * @param after last key of the previous page ({@code null} = from the start)
     */
    Page page(Long after, int size);

    /**
     * @param next {@code null} on the last page
     */
    record Page(List<EsDocument> documents, Long next) {
    }
}
