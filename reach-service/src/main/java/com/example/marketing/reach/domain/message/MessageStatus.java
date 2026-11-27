package com.example.marketing.reach.domain.message;

/**
 * Message states (PRD 6.11) with their rank: receipts only move a message to a higher rank, so duplicate or
 * out-of-order receipts never move it back. FAILED and SKIPPED are final.
 */
public enum MessageStatus {
    PENDING(0),
    DEFERRED(0),
    SENT(1),
    DELIVERED(2),
    OPENED(3),
    CLICKED(4),
    FAILED(9),
    SKIPPED(9);

    public static final int FINAL_RANK = 9;

    private final int rank;

    MessageStatus(int rank) {
        this.rank = rank;
    }

    public int rank() {
        return rank;
    }

    public boolean finalState() {
        return rank == FINAL_RANK;
    }
}
