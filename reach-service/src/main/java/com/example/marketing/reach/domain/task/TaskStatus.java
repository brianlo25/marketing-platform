package com.example.marketing.reach.domain.task;

import java.util.EnumSet;
import java.util.Set;

/**
 * Task states (PRD 6.10). Scheduled tasks: DRAFT, SCHEDULED, RUNNING, PAUSED, COMPLETED, CANCELLED, FAILED.
 * Event tasks: DRAFT, ACTIVE, PAUSED, ENDED.
 */
public enum TaskStatus {
    DRAFT,
    SCHEDULED,
    RUNNING,
    PAUSED,
    COMPLETED,
    CANCELLED,
    FAILED,
    ACTIVE,
    ENDED;

    /** States in which a task holds its template and audience: they cannot change underneath it. */
    public static final Set<TaskStatus> IN_PROGRESS = EnumSet.of(SCHEDULED, RUNNING, PAUSED, ACTIVE);

    public boolean finished() {
        return this == COMPLETED || this == CANCELLED || this == FAILED || this == ENDED;
    }
}
