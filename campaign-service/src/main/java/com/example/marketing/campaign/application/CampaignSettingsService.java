package com.example.marketing.campaign.application;

import com.example.marketing.campaign.domain.CampaignErrorCode;
import com.example.marketing.campaign.domain.port.CampaignSettings;
import com.example.marketing.common.audit.AuditLogWriter;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.security.AdminPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code /api/v1/admin/campaign-settings/{key}} (PRD 6.4.4, 6.8): known keys with validation; values are JSON.
 */
@Service
public class CampaignSettingsService {

    /** Known keys, their defaults and validation. */
    private static final Map<String, Definition> DEFINITIONS = Map.of(
            CampaignSettings.FREE_SHIPPING_COST, new Definition(
                    CampaignSettings.DEFAULT_FREE_SHIPPING_COST.toPlainString(),
                    v -> v.isNumber() && v.decimalValue().signum() > 0
                            && v.decimalValue().scale() <= 2 && v.decimalValue().compareTo(new BigDecimal("100000")) < 0,
                    "must be a positive amount with at most 2 decimals"),
            CampaignSettings.PARTICIPATION_USER_QPS, new Definition(
                    Integer.toString(CampaignSettings.DEFAULT_PARTICIPATION_USER_QPS),
                    v -> v.isIntegralNumber() && v.intValue() >= 1 && v.intValue() <= 100,
                    "must be an integer between 1 and 100"));

    private final CampaignSettings settings;
    private final AuditLogWriter auditLog;
    private final TransactionTemplate tx;

    public CampaignSettingsService(CampaignSettings settings, AuditLogWriter auditLog, TransactionTemplate tx) {
        this.settings = settings;
        this.auditLog = auditLog;
        this.tx = tx;
    }

    /**
     * @return the configured value, or the default
     */
    public SettingView get(String key) {
        Definition definition = definition(key);
        return settings.raw(key).map(v -> new SettingView(key, v, false))
                .orElse(new SettingView(key, definition.defaultValue(), true));
    }

    public SettingView put(AdminPrincipal admin, String key, JsonNode value) {
        Definition definition = definition(key);
        if (value == null || !definition.valid().test(value)) {
            throw new BizException(CampaignErrorCode.SETTING_INVALID, key + " " + definition.rule());
        }
        String previous = settings.raw(key).orElse(definition.defaultValue());
        tx.executeWithoutResult(status -> {
            settings.save(key, value.toString(), admin.adminId());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("from", previous);
            detail.put("to", value.toString());
            auditLog.write(admin, "CAMPAIGN_SETTING_UPDATE", "CAMPAIGN_SETTING", key, detail);
        });
        return get(key);
    }

    private static Definition definition(String key) {
        Definition definition = DEFINITIONS.get(key);
        if (definition == null) {
            throw new BizException(CampaignErrorCode.SETTING_INVALID, "Unknown setting " + key);
        }
        return definition;
    }

    /**
     * @param value     JSON value
     * @param isDefault whether the key is not configured
     */
    public record SettingView(String key, String value, boolean isDefault) {
    }

    private record Definition(String defaultValue, Predicate<JsonNode> valid, String rule) {
    }
}
