package com.example.marketing.api.user;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Payload of {@code USER_REGISTERED} (all fields) and {@code USER_PROFILE_UPDATED} (only changed fields are
 * non-null) on {@code MKT_USER_EVENT}. Contact details are never part of events (docs/design/04-mq.md 4.2).
 *
 * @param memberLevel {@code NORMAL}, {@code SILVER}, {@code GOLD}, {@code PLATINUM}
 * @param gender      {@code M}, {@code F}, {@code U}
 * @param updatedAt   source change time; older events must not overwrite newer data
 */
public record UserProfileEvent(Long userId, Instant registerAt, String memberLevel, String gender,
                               LocalDate birthDate, String city, Instant updatedAt) {
}
