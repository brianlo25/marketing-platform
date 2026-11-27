package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.audience.domain.audience.AudienceVersion;
import com.example.marketing.audience.domain.rule.CompiledRule;
import com.example.marketing.audience.domain.rule.RawRuleNode;
import com.example.marketing.audience.domain.rule.RuleTreeCompiler;
import com.example.marketing.audience.domain.rule.RuleTreeInvalidException;
import com.example.marketing.common.error.BizException;
import org.springframework.stereotype.Component;

/**
 * Compiles rule trees: new trees against the current tags ({@code 20003} with the violation list on failure),
 * stored versions against the cached catalog.
 */
@Component
public class RuleTrees {

    private final TagCatalogProvider catalog;

    public RuleTrees(TagCatalogProvider catalog) {
        this.catalog = catalog;
    }

    /**
     * @throws BizException {@code RULE_TREE_INVALID} with {@code data = [{path, message}]}
     */
    public CompiledRule compileNew(RawRuleNode tree) {
        try {
            return RuleTreeCompiler.compileNew(tree, catalog.current());
        } catch (RuleTreeInvalidException e) {
            throw new BizException(AudienceErrorCode.RULE_TREE_INVALID, "Rule tree is invalid", e.violations());
        }
    }

    public CompiledRule compileStored(AudienceVersion version) {
        return RuleTreeCompiler.compileStored(version.ruleTree(), catalog.cached());
    }
}
