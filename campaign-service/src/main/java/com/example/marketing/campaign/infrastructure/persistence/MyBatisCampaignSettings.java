package com.example.marketing.campaign.infrastructure.persistence;

import com.example.marketing.campaign.domain.port.CampaignSettings;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Reads {@code campaign_setting}; absent or unreadable keys fall back to the documented defaults.
 */
@Component
public class MyBatisCampaignSettings implements CampaignSettings {

    static final String FREE_SHIPPING_COST = "free_shipping_cost";
    private static final Logger log = LoggerFactory.getLogger(MyBatisCampaignSettings.class);

    private final CampaignSettingMapper mapper;
    private final ObjectMapper objectMapper;

    public MyBatisCampaignSettings(CampaignSettingMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    @Override
    public BigDecimal freeShippingCost() {
        String value = mapper.findValue(FREE_SHIPPING_COST);
        if (value == null) {
            return DEFAULT_FREE_SHIPPING_COST;
        }
        try {
            JsonNode node = objectMapper.readTree(value);
            if (node.isNumber() && node.decimalValue().signum() > 0) {
                return node.decimalValue().setScale(2, java.math.RoundingMode.HALF_UP);
            }
        } catch (JsonProcessingException e) {
            // fall through to the default
        }
        log.warn("Invalid {} setting {}, using default {}", FREE_SHIPPING_COST, value, DEFAULT_FREE_SHIPPING_COST);
        return DEFAULT_FREE_SHIPPING_COST;
    }
}
