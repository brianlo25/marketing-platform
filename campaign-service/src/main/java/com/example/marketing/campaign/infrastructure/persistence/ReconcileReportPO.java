package com.example.marketing.campaign.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code reconcile_report}.
 */
@Getter
@Setter
public class ReconcileReportPO {

    private Long id;
    private Long campaignId;
    private String triggerType;
    private Instant windowEnd;
    private int journalChecked;
    private int journalRepaired;
    private int journalReverted;
    private String prizeDiffs;
    private BigDecimal budgetDiff;
    private int userCountFixed;
    private String status;
    private Instant createdAt;
}
