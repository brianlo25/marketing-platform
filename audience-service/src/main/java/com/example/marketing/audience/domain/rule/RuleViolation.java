package com.example.marketing.audience.domain.rule;

/**
 * One rule tree validation error.
 *
 * @param path node path, e.g. {@code children[1].children[0]}; {@code $} is the root
 */
public record RuleViolation(String path, String message) {
}
