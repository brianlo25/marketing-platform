package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.participation.ReconcileReport;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Persistence of reconciliation reports.
 */
public interface ReconcileReportRepository {

    void insert(ReconcileReport report);

    /**
     * @return the window end of the latest report, the lower bound for the next per-user comparison
     */
    Optional<Instant> lastWindowEnd(long campaignId);

    List<ReconcileReport> search(Long campaignId, String status, int offset, int limit);

    int count(Long campaignId, String status);
}
