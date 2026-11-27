package com.example.marketing.audience.domain.rule;

import java.util.List;

/**
 * The rule tree failed validation; carries every violation found.
 */
public class RuleTreeInvalidException extends RuntimeException {

    private final transient List<RuleViolation> violations;

    public RuleTreeInvalidException(List<RuleViolation> violations) {
        super("Rule tree is invalid: " + violations);
        this.violations = List.copyOf(violations);
    }

    public List<RuleViolation> violations() {
        return violations;
    }
}
