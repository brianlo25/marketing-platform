package com.example.marketing.reach.domain.task;

/**
 * Audience locked for a task when it is scheduled (docs/design/03-api.md section 2.4).
 *
 * @param audienceType {@code STATIC} or {@code DYNAMIC}
 * @param versionNo    locked version (DYNAMIC)
 * @param snapshotId   locked snapshot (STATIC)
 */
public record AudienceLock(String audienceType, Integer versionNo, Long snapshotId) {

    public static final String STATIC = "STATIC";
    public static final String DYNAMIC = "DYNAMIC";

    public boolean isStatic() {
        return STATIC.equals(audienceType);
    }
}
