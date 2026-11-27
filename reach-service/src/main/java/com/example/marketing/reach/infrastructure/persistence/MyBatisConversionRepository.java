package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.message.ConversionRepository;
import com.example.marketing.reach.domain.task.ConversionGoal;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link ConversionRepository}.
 */
@Repository
public class MyBatisConversionRepository implements ConversionRepository {

    private final ConversionMapper mapper;

    public MyBatisConversionRepository(ConversionMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public boolean insert(long id, long messageId, long taskId, long userId, ConversionGoal type, long refId,
                          BigDecimal amount, Instant convertedAt, Instant now) {
        try {
            mapper.insert(id, messageId, taskId, userId, type, refId, amount, convertedAt, now);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public Optional<Attributable> findAttributable(long userId, ConversionGoal goal, Long campaignId, Instant since,
                                                   Instant until) {
        Map<String, Object> row = mapper.findAttributable(userId, goal, campaignId, since, until);
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(new Attributable(number(row, "messageId").longValue(),
                number(row, "taskId").longValue()));
    }

    @Override
    public Totals totals(long taskId) {
        Map<String, Object> row = mapper.totals(taskId);
        Number conversions = number(row, "conversions");
        Number amount = number(row, "amount");
        return new Totals(conversions == null ? 0 : conversions.longValue(),
                amount == null ? BigDecimal.ZERO : new BigDecimal(amount.toString()));
    }

    @Override
    public Map<Long, BigDecimal> amounts(Collection<Long> messageIds) {
        Map<Long, BigDecimal> amounts = new HashMap<>();
        if (messageIds.isEmpty()) {
            return amounts;
        }
        for (Map<String, Object> row : mapper.amounts(messageIds)) {
            amounts.put(number(row, "messageId").longValue(), new BigDecimal(number(row, "amount").toString()));
        }
        return amounts;
    }

    private static Number number(Map<String, Object> row, String key) {
        if (row == null) {
            return null;
        }
        Object value = row.containsKey(key) ? row.get(key) : row.get(key.toUpperCase());
        return (Number) value;
    }
}
