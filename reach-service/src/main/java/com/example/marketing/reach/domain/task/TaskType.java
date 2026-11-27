package com.example.marketing.reach.domain.task;

/**
 * {@code SCHEDULED}: one batch run at a time (PRD RCH-004); {@code EVENT}: triggered per user (RCH-015, M5).
 */
public enum TaskType {
    SCHEDULED,
    EVENT
}
