package com.example.marketing.api.audience;

/**
 * Body of {@code POST /internal/v1/eligibility/check} (docs/design/03-api.md section 2.4). Checked in order: user
 * exists → member level → new customer → audience.
 *
 * @param minMemberLevel {@code null} = no level threshold
 * @param audience       {@code null} = no audience threshold
 */
public record EligibilityCheckRequest(Long userId, String minMemberLevel, boolean newCustomerOnly,
                                      AudienceRef audience) {

    /**
     * Locked audience reference: version (DYNAMIC) or snapshot (STATIC).
     */
    public record AudienceRef(Long audienceId, Integer versionNo, Long snapshotId) {
    }
}
