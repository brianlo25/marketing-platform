package com.example.marketing.reach.domain.template;

/**
 * Reach channels and their content rules (PRD RCH-001, 6.18).
 */
public enum Channel {

    /** Title ≤ 50, body ≤ 200, optional link. Simulated by mock-service. */
    APP_PUSH(true, 50, 200, true, true, true),
    /** Body ≤ 70 (one message). Simulated by mock-service. */
    SMS(false, 0, 70, false, true, true),
    /** Subject ≤ 100, HTML body. Simulated by mock-service. */
    EMAIL(true, 100, 20_000, false, true, true),
    /** Title ≤ 50, body ≤ 1,000, optional link. Platform inbox: written = delivered (design README C4). */
    IN_APP(true, 50, 1000, true, false, false);

    private final boolean hasTitle;
    private final int titleMax;
    private final int contentMax;
    private final boolean hasLink;
    private final boolean external;
    private final boolean countsTowardGlobalCap;

    Channel(boolean hasTitle, int titleMax, int contentMax, boolean hasLink, boolean external,
            boolean countsTowardGlobalCap) {
        this.hasTitle = hasTitle;
        this.titleMax = titleMax;
        this.contentMax = contentMax;
        this.hasLink = hasLink;
        this.external = external;
        this.countsTowardGlobalCap = countsTowardGlobalCap;
    }

    /** Title (subject for EMAIL) is required for channels that have one. */
    public boolean hasTitle() {
        return hasTitle;
    }

    public int titleMax() {
        return titleMax;
    }

    public int contentMax() {
        return contentMax;
    }

    public boolean hasLink() {
        return hasLink;
    }

    /** Sent through an external provider (mock-service); otherwise delivered inside the platform. */
    public boolean external() {
        return external;
    }

    /** Counts toward the global daily marketing cap (PRD 6.12: IN_APP does not). */
    public boolean countsTowardGlobalCap() {
        return countsTowardGlobalCap;
    }

    public static Channel parse(String value) {
        if (value == null) {
            return null;
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
