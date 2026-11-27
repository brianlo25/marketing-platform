package com.example.marketing.api.audience;

/**
 * Locked audience returned by the reference API.
 *
 * @param audienceType {@code STATIC} or {@code DYNAMIC}
 * @param versionNo    locked version (DYNAMIC), otherwise {@code null}
 * @param snapshotId   locked snapshot (STATIC), otherwise {@code null}
 */
public record AudienceReferenceResponse(String audienceType, Integer versionNo, Long snapshotId) {
}
