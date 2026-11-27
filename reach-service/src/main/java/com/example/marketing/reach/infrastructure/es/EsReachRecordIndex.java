package com.example.marketing.reach.infrastructure.es;

import com.example.marketing.common.es.EsDocumentWriter;
import com.example.marketing.common.es.EsRebuildSource;
import com.example.marketing.reach.domain.message.MessageRepository;
import com.example.marketing.reach.domain.message.ReachMessage;
import com.example.marketing.reach.domain.port.ReachRecordIndex;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Writes {@code mkt_reach_record} documents read from MySQL (ADR-0008), and is the rebuild source of the index
 * (PRD RCH-029).
 */
@Component
public class EsReachRecordIndex implements ReachRecordIndex, EsRebuildSource {

    private final MessageRepository messages;
    private final com.example.marketing.reach.domain.message.ConversionRepository conversions;
    private final EsDocumentWriter writer;
    private final Clock clock;

    public EsReachRecordIndex(MessageRepository messages,
                              com.example.marketing.reach.domain.message.ConversionRepository conversions,
                              EsDocumentWriter writer, Clock clock) {
        this.messages = messages;
        this.conversions = conversions;
        this.writer = writer;
        this.clock = clock;
    }

    @Override
    public int index(Collection<Long> messageIds) {
        if (messageIds.isEmpty()) {
            return 0;
        }
        Instant readAt = clock.instant();
        List<ReachMessage> rows = messages.findByIds(messageIds);
        var docs = ReachRecordDocuments.build(rows, conversions.amounts(rows.stream().map(ReachMessage::getId)
                .toList()), readAt);
        writer.write(ReachRecordDocuments.ALIAS, docs);
        return docs.size();
    }

    @Override
    public String alias() {
        return ReachRecordDocuments.ALIAS;
    }

    @Override
    public Page page(Long after, int size) {
        Instant readAt = clock.instant();
        List<ReachMessage> page = messages.page(after == null ? 0 : after, size);
        Long next = page.size() < size ? null : page.get(page.size() - 1).getId();
        return new Page(ReachRecordDocuments.build(page, conversions.amounts(page.stream().map(ReachMessage::getId)
                .toList()), readAt), next);
    }
}
