package com.example.marketing.audience.domain.snapshot;

/**
 * {@code PENDING → RUNNING → COMPLETED / FAILED}; only {@code COMPLETED} snapshots can be used (PRD 6.9.5 rule 3).
 */
public enum SnapshotStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED;

    public boolean isFinished() {
        return this == COMPLETED || this == FAILED;
    }
}
