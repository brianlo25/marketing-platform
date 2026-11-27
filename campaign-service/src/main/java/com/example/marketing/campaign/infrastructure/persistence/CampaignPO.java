package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.model.AudienceType;
import com.example.marketing.campaign.domain.model.CampaignStatus;
import com.example.marketing.campaign.domain.model.MemberLevel;
import com.example.marketing.campaign.domain.model.PlayType;
import com.example.marketing.campaign.domain.model.PreheatStatus;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code campaign}.
 */
@Getter
@Setter
public class CampaignPO {

    private Long id;
    private String name;
    private String description;
    private PlayType playType;
    private CampaignStatus status;
    private Instant startAt;
    private Instant endAt;
    private BigDecimal budgetAmount;
    private MemberLevel minMemberLevel;
    private boolean newCustomerOnly;
    private Long audienceId;
    private AudienceType audienceType;
    private Integer audienceVersion;
    private Long audienceSnapshotId;
    private Integer limitTotal;
    private Integer limitDaily;
    private String mutexGroup;
    private PreheatStatus preheatStatus;
    private Instant preheatedAt;
    private String createdBy;
    private String submittedBy;
    private Instant submittedAt;
    private String reviewedBy;
    private Instant reviewedAt;
    private String rejectReason;
    private String offlineReason;
    private Instant offlineAt;
    private boolean deleted;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
