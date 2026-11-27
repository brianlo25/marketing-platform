package com.example.marketing.reach.infrastructure.persistence;

/**
 * Escapes a user keyword for {@code LIKE ... ESCAPE '!'} (no {@code ${}} in mappers, CLAUDE.md section 7).
 */
final class Likes {

    private Likes() {
    }

    static String escape(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return keyword.trim().replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
