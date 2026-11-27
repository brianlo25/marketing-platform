package com.example.marketing.api.audience;

import java.util.List;

/**
 * Members among the requested users.
 */
public record AudienceMatchResponse(List<Long> matchedUserIds) {
}
