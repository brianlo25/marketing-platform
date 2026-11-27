package com.example.marketing.reach.domain.task;

/**
 * What to do with a message that falls in quiet hours (PRD 6.13 rule 3).
 */
public enum QuietPolicy {
    /** Send after the quiet hours end, with a random spread. */
    DEFER,
    /** Skip with {@code QUIET_HOURS}. */
    SKIP
}
