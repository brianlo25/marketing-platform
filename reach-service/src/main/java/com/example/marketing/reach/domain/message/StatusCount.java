package com.example.marketing.reach.domain.message;

/**
 * Messages of a task grouped by status and skip reason. The reached counts come from the timestamps, so a
 * message that was delivered and then clicked counts as sent, delivered, opened and clicked (PRD 8.1).
 */
public record StatusCount(MessageStatus status, SkipReason skipReason, long count, long sent, long delivered,
                          long opened, long clicked) {
}
