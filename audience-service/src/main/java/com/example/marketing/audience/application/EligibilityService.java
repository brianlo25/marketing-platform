package com.example.marketing.audience.application;

import com.example.marketing.api.audience.EligibilityCheckRequest;
import com.example.marketing.api.audience.EligibilityCheckResponse;
import com.example.marketing.audience.domain.profile.EligibilityRules;
import com.example.marketing.audience.domain.profile.EligibilityRules.FailedRule;
import com.example.marketing.audience.domain.profile.MemberLevel;
import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.profile.UserProfileReader;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import java.time.Clock;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Campaign participation thresholds (docs/design/03-api.md section 2.4; PRD 6.3).
 */
@Service
public class EligibilityService {

    private final UserProfileReader profiles;
    private final Clock clock;

    public EligibilityService(UserProfileReader profiles, Clock clock) {
        this.profiles = profiles;
        this.clock = clock;
    }

    public EligibilityCheckResponse check(EligibilityCheckRequest request) {
        if (request.userId() == null) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "userId is required");
        }
        MemberLevel minLevel = request.minMemberLevel() == null ? null : MemberLevel.valueOf(request.minMemberLevel());
        UserProfile profile = profiles.basic(request.userId()).orElse(null);
        Optional<FailedRule> failed = EligibilityRules.check(profile, minLevel, request.newCustomerOnly(),
                clock.instant());
        if (failed.isPresent()) {
            return EligibilityCheckResponse.failed(failed.get().name());
        }
        if (request.audience() != null) {
            // audience rules and snapshots arrive in M3; campaigns cannot lock an audience before then
            throw new BizException(CommonErrorCode.DEPENDENCY_UNAVAILABLE, "Audience matching is not available yet");
        }
        return EligibilityCheckResponse.ok();
    }
}
