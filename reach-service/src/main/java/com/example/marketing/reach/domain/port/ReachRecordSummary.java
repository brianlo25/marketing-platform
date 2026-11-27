package com.example.marketing.reach.domain.port;

import com.example.marketing.reach.domain.message.TaskReport;
import com.example.marketing.reach.domain.template.Channel;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Outcome summary by channel or business day (PRD RCH-028) from {@code mkt_reach_record}; throws
 * {@link ReachRecordSearch.SearchUnavailableException} when Elasticsearch cannot answer.
 */
public interface ReachRecordSummary {

    List<Row> summarize(Query query);

    enum GroupBy {
        CHANNEL,
        DAY
    }

    /**
     * @param from first business day (inclusive), {@code to} last business day (inclusive)
     */
    record Query(Long taskId, Channel channel, LocalDate from, LocalDate to, GroupBy groupBy) {
    }

    /**
     * @param key channel name or business day ({@code yyyy-MM-dd})
     */
    record Row(String key, long messages, long sent, long delivered, long opened, long clicked, long converted,
               BigDecimal conversionAmount, Rates rates) {

        public static Row of(String key, long messages, long sent, long delivered, long opened, long clicked,
                             long converted, BigDecimal conversionAmount) {
            return new Row(key, messages, sent, delivered, opened, clicked, converted, conversionAmount,
                    new Rates(TaskReport.rate(delivered, sent), TaskReport.rate(opened, delivered),
                            TaskReport.rate(clicked, delivered), TaskReport.rate(converted, delivered)));
        }
    }

    /** Same definitions as the task report (PRD 8): over sent, then over delivered. */
    record Rates(BigDecimal deliveryRate, BigDecimal openRate, BigDecimal ctr, BigDecimal conversionRate) {
    }
}
