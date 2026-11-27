package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.participation.CampaignSnapshot;

/**
 * Member level / new customer / audience thresholds, answered by audience-service (PRD 6.3, CMP-201~203).
 */
public interface EligibilityPort {

    /**
     * @throws EligibilityUnavailableException when the answer cannot be obtained; callers fail closed (PRD 6.2)
     */
    Verdict check(long userId, CampaignSnapshot campaign);

    enum Verdict {
        ELIGIBLE,
        USER_NOT_FOUND,
        MEMBER_LEVEL,
        NEW_CUSTOMER,
        AUDIENCE
    }

    class EligibilityUnavailableException extends RuntimeException {

        public EligibilityUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
