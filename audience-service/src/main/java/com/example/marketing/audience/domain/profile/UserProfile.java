package com.example.marketing.audience.domain.profile;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Attributes of one user as copied from the member system (docs/design/02-erd.md section 2.2).
 *
 * @param sourceUpdatedAt time of the upstream event that last changed the copy
 */
public record UserProfile(long userId, MemberLevel memberLevel, String gender, LocalDate birthDate, String city,
                          Instant registerAt, int totalOrderCount, Instant sourceUpdatedAt) {
}
