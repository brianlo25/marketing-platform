package com.example.marketing.audience.domain.rule;

/**
 * A validated rule tree with the facts it needs.
 *
 * @param depth     levels including leaves (a single condition has depth 1)
 * @param leafCount number of conditions
 */
public record CompiledRule(RuleNode root, int depth, int leafCount, FactNeeds needs) {
}
