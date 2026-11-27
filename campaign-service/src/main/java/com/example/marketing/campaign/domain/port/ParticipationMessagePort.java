package com.example.marketing.campaign.domain.port;

import com.example.marketing.campaign.domain.participation.Deduction;
import com.example.marketing.campaign.domain.participation.ParticipationRequest;
import java.util.function.Supplier;

/**
 * Sends {@code MKT_CAMPAIGN_PARTICIPATED} as a transactional message whose local transaction is the Redis
 * deduction (ADR-0002): the message becomes visible if and only if the deduction succeeded.
 */
public interface ParticipationMessagePort {

    /**
     * @param deduction the local transaction; runs after the half message is stored by the broker
     * @return the deduction result
     * @throws DeductionUncertainException when the local transaction outcome is unknown (left to the check-back)
     * @throws com.example.marketing.common.error.BizException {@code PARTICIPATION_SYSTEM_BUSY} when the broker
     *                                                          is unavailable (nothing was deducted)
     */
    Deduction sendAndDeduct(ParticipationRequest request, Supplier<Deduction> deduction);

    class DeductionUncertainException extends RuntimeException {

        public DeductionUncertainException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
