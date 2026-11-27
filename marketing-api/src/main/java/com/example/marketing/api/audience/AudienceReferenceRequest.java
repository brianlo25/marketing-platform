package com.example.marketing.api.audience;

/**
 * Body of {@code POST /internal/v1/audiences/{id}/references} (docs/design/03-api.md section 2.4). Locks the
 * audience version (DYNAMIC) or latest completed snapshot (STATIC) for the referencing object; repeated calls
 * upsert.
 *
 * @param refType {@link #REF_TYPE_CAMPAIGN} or {@link #REF_TYPE_REACH_TASK}
 * @param refId   id of the referencing campaign or task
 */
public record AudienceReferenceRequest(String refType, Long refId) {

    public static final String REF_TYPE_CAMPAIGN = "CAMPAIGN";
    public static final String REF_TYPE_REACH_TASK = "REACH_TASK";
}
