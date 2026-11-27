package com.example.marketing.audience.domain.snapshot;

/**
 * {@code MANUAL}: an operator froze a STATIC audience; {@code TASK}: a one-off snapshot of a DYNAMIC audience for
 * a reach task run (PRD 6.9.5 rule 2); {@code IMPORT}: the content of an imported audience.
 */
public enum SnapshotPurpose {
    MANUAL,
    TASK,
    IMPORT
}
