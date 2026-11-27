package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.behavior.BehaviorRepository;
import com.example.marketing.audience.domain.rule.BehaviorStats;
import com.example.marketing.audience.domain.tag.BehaviorEventType;
import com.example.marketing.common.id.IdGenerator;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link BehaviorRepository}.
 */
@Repository
public class MyBatisBehaviorRepository implements BehaviorRepository {

    private final BehaviorMapper mapper;
    private final IdGenerator idGenerator;

    public MyBatisBehaviorRepository(BehaviorMapper mapper, IdGenerator idGenerator) {
        this.mapper = mapper;
        this.idGenerator = idGenerator;
    }

    @Override
    public void increment(long userId, BehaviorEventType type, LocalDate bizDate, BigDecimal amount, Instant now) {
        mapper.increment(idGenerator.nextId(), userId, type, bizDate, amount == null ? BigDecimal.ZERO : amount, now);
    }

    @Override
    public Map<Long, BehaviorStats> load(Collection<Long> userIds, Set<BehaviorEventType> types, LocalDate from) {
        Map<Long, BehaviorStats> result = new HashMap<>();
        if (userIds.isEmpty() || types.isEmpty()) {
            return result;
        }
        for (BehaviorDailyPO row : mapper.load(userIds, types, from)) {
            result.computeIfAbsent(row.getUserId(), id -> new BehaviorStats())
                    .add(row.getEventType(), row.getBizDate(), row.getEventCount(), row.getAmountSum());
        }
        return result;
    }
}
