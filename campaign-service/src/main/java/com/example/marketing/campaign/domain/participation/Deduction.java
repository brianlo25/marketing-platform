package com.example.marketing.campaign.domain.participation;

import com.example.marketing.campaign.domain.CampaignErrorCode;

/**
 * Result of the atomic Redis deduction ({@code participate.lua}).
 *
 * @param prizeId    final prize; 0 = MISS (a lottery prize may have turned into a MISS)
 * @param dailyCount the user's participations today after this one
 */
public record Deduction(Code code, int seq, long prizeId, int dailyCount) {

    public boolean succeeded() {
        return code == Code.OK;
    }

    public enum Code {
        OK(null),
        NOT_ACTIVE(CampaignErrorCode.CAMPAIGN_NOT_ACTIVE),
        TOTAL_LIMIT(CampaignErrorCode.TOTAL_LIMIT_EXCEEDED),
        DAILY_LIMIT(CampaignErrorCode.DAILY_LIMIT_EXCEEDED),
        SOLD_OUT(CampaignErrorCode.SOLD_OUT),
        BUDGET_EXHAUSTED(CampaignErrorCode.BUDGET_EXHAUSTED);

        private final CampaignErrorCode errorCode;

        Code(CampaignErrorCode errorCode) {
            this.errorCode = errorCode;
        }

        public CampaignErrorCode errorCode() {
            return errorCode;
        }
    }
}
