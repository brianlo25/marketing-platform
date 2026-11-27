package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.port.RedemptionRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link RedemptionRepository}.
 */
@Repository
public class MyBatisRedemptionRepository implements RedemptionRepository {

    private final RedemptionMapper mapper;
    private final ObjectMapper objectMapper;

    public MyBatisRedemptionRepository(RedemptionMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean insert(long id, long orderId, long userId, BigDecimal orderAmount, List<Long> couponIds,
                          String result, String failReason, Instant at) {
        try {
            mapper.insert(id, orderId, userId, orderAmount,
                    objectMapper.writeValueAsString(couponIds.stream().map(String::valueOf).toList()), result,
                    failReason, at);
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public String resultOf(long orderId) {
        return mapper.resultOf(orderId);
    }
}
