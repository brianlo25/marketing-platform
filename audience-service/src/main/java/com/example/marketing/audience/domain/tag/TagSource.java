package com.example.marketing.audience.domain.tag;

/**
 * Where a tag value comes from (docs/design/02-erd.md section 2.1).
 */
public enum TagSource {
    /** a {@code user_profile} column */
    PROFILE,
    /** computed from the profile, e.g. age */
    DERIVED,
    /** {@code user_tag_value}, written through the admin API */
    CUSTOM,
    /** a behaviour event type aggregated in {@code user_behavior_daily} */
    EVENT
}
