package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.tag.BehaviorEventType;
import java.math.BigDecimal;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code user_behavior_daily} (read side).
 */
@Getter
@Setter
public class BehaviorDailyPO {

    private Long userId;
    private BehaviorEventType eventType;
    private LocalDate bizDate;
    private int eventCount;
    private BigDecimal amountSum;
}
