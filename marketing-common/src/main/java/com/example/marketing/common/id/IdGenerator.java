package com.example.marketing.common.id;

/**
 * Generates globally unique, roughly time-ordered 64-bit IDs used as primary keys.
 */
public interface IdGenerator {

    long nextId();
}
