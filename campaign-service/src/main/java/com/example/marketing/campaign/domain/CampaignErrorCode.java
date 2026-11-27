package com.example.marketing.campaign.domain;

import com.example.marketing.common.error.ErrorCode;

/**
 * campaign-service error codes (1xxxx), see docs/design/03-api.md section 6.2.
 */
public enum CampaignErrorCode implements ErrorCode {

    CAMPAIGN_NOT_FOUND(10001, "Campaign not found", 404),
    CAMPAIGN_STATUS_INVALID(10002, "Operation not allowed in the current campaign status", 409),
    CAMPAIGN_NOT_EDITABLE(10003, "Campaign is not editable", 409),
    CAMPAIGN_VALIDATION_FAILED(10004, "Campaign validation failed", 400),
    SELF_REVIEW_FORBIDDEN(10005, "Cannot review a campaign you created", 403),
    CAMPAIGN_ALREADY_EXPIRED(10006, "Campaign end time has passed", 409),
    STOCK_DECREASE_NOT_ALLOWED(10007, "Stock can only be increased", 400),
    END_TIME_SHORTEN_NOT_ALLOWED(10008, "End time can only be extended", 400),
    PREHEAT_FAILED(10009, "Campaign preheat failed", 500),
    AUDIENCE_REFERENCE_FAILED(10010, "Cannot lock the referenced audience", 503),

    CAMPAIGN_NOT_ACTIVE(11001, "Campaign is not active", 409),
    PARTICIPANT_BLOCKED(11002, "Participation is not allowed", 403),
    PARTICIPATION_RATE_LIMITED(11003, "Too many participation requests", 429),
    MEMBER_LEVEL_NOT_MET(11004, "Member level requirement not met", 403),
    NEW_CUSTOMER_ONLY(11005, "Only new customers can participate", 403),
    AUDIENCE_NOT_MATCHED(11006, "User is not in the target audience", 403),
    MUTEX_CAMPAIGN_JOINED(11007, "Already won a campaign in the same mutex group", 409),
    TOTAL_LIMIT_EXCEEDED(11008, "Participation limit reached", 409),
    DAILY_LIMIT_EXCEEDED(11009, "Daily participation limit reached", 409),
    SOLD_OUT(11010, "Sold out", 409),
    BUDGET_EXHAUSTED(11011, "Campaign budget exhausted", 409),
    IDEMPOTENCY_KEY_REQUIRED(11012, "Idempotency-Key header is required", 400),
    PARTICIPATION_PROCESSING(11013, "The same request is being processed", 409),
    ELIGIBILITY_UNAVAILABLE(11014, "System busy, please try again later", 503),
    PARTICIPATION_SYSTEM_BUSY(11015, "System busy, please try again later", 503),

    COUPON_NOT_FOUND(12001, "Coupon not found", 404),

    BLACKLIST_NOT_FOUND(13001, "Blacklist entry not found", 404),
    SETTING_INVALID(13002, "Invalid setting", 400);

    private final int code;
    private final String defaultMessage;
    private final int httpStatus;

    CampaignErrorCode(int code, String defaultMessage, int httpStatus) {
        this.code = code;
        this.defaultMessage = defaultMessage;
        this.httpStatus = httpStatus;
    }

    /**
     * @throws IllegalArgumentException for a code that is not a campaign error code
     */
    public static CampaignErrorCode fromCode(int code) {
        for (CampaignErrorCode value : values()) {
            if (value.code == code) {
                return value;
            }
        }
        throw new IllegalArgumentException("Unknown campaign error code " + code);
    }

    @Override
    public int code() {
        return code;
    }

    @Override
    public String defaultMessage() {
        return defaultMessage;
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }
}
