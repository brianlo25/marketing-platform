package com.example.marketing.audience.application;

import com.example.marketing.api.audience.EligibilityCheckRequest;
import com.example.marketing.api.audience.EligibilityCheckRequest.AudienceRef;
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
 * Campaign participation thresholds (docs/design/03-api.md section 2.4; PRD 6.3), in order: user exists → member
 * level → new customer → audience. The audience step uses the version (DYNAMIC) or snapshot (STATIC) the campaign
 * locked on submit.
 */
@Service
public class EligibilityService {

    private final UserProfileReader profiles;
    private final MatchService matches;
    private final Clock clock;

    public EligibilityService(UserProfileReader profiles, MatchService matches, Clock clock) {
        this.profiles = profiles;
        this.matches = matches;
        this.clock = clock;
    }

    public EligibilityCheckResponse check(EligibilityCheckRequest request) {
        if (request.userId() == null) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "userId is required");
        }
        MemberLevel minLevel;
        try {
            minLevel = request.minMemberLevel() == null ? null : MemberLevel.valueOf(request.minMemberLevel());
        } catch (IllegalArgumentException e) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "minMemberLevel is invalid");
        }
        UserProfile profile = profiles.basic(request.userId()).orElse(null);
        Optional<FailedRule> failed = EligibilityRules.check(profile, minLevel, request.newCustomerOnly(),
                clock.instant());
        if (failed.isPresent()) {
            return EligibilityCheckResponse.failed(failed.get().name());
        }
        AudienceRef audience = request.audience();
        if (audience != null) {
            if (audience.audienceId() == null) {
                throw new BizException(CommonErrorCode.BAD_REQUEST, "audience.audienceId is required");
            }
            if (!matches.matches(audience.audienceId(), audience.versionNo(), audience.snapshotId(),
                    request.userId())) {
                return EligibilityCheckResponse.failed(FailedRule.AUDIENCE.name());
            }
        }
        return EligibilityCheckResponse.ok();
    }
}
