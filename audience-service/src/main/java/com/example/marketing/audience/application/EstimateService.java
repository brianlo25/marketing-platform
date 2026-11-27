package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.rule.CompiledRule;
import com.example.marketing.audience.domain.rule.RawRuleNode;
import com.example.marketing.audience.domain.rule.RuleEvaluator;
import com.example.marketing.audience.domain.rule.UserFacts;
import com.example.marketing.audience.domain.rule.UserFactsLoader;
import com.example.marketing.common.time.BusinessClock;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Size estimate of an unsaved rule tree (PRD AUD-009; docs/design/03-api.md section 2.2): up to 200,000 users
 * are counted exactly; above that about 20,000 users ({@code MOD(user_id, k) = 0}) are evaluated and the count is
 * scaled by {@code k}.
 */
@Service
public class EstimateService {

    static final int FULL_SCAN_LIMIT = 200_000;
    static final int SAMPLE_TARGET = 20_000;
    static final int PAGE_SIZE = 1000;

    private final RuleTrees ruleTrees;
    private final UserFactsLoader factsLoader;
    private final Clock clock;

    public EstimateService(RuleTrees ruleTrees, UserFactsLoader factsLoader, Clock clock) {
        this.ruleTrees = ruleTrees;
        this.factsLoader = factsLoader;
        this.clock = clock;
    }

    public Estimate estimate(RawRuleNode ruleTree) {
        long started = System.nanoTime();
        CompiledRule rule = ruleTrees.compileNew(ruleTree);
        int users = factsLoader.countUsers();
        Integer modulo = users > FULL_SCAN_LIMIT ? (int) Math.ceil(users / (double) SAMPLE_TARGET) : null;
        Instant now = clock.instant();
        LocalDate today = BusinessClock.bizDate(now);
        long cursor = 0;
        int scanned = 0;
        long matched = 0;
        while (true) {
            List<UserFacts> page = factsLoader.page(cursor, PAGE_SIZE, rule.needs(), modulo, today);
            if (page.isEmpty()) {
                break;
            }
            for (UserFacts facts : page) {
                if (RuleEvaluator.matches(rule.root(), facts, now)) {
                    matched++;
                }
            }
            scanned += page.size();
            cursor = page.get(page.size() - 1).userId();
            if (page.size() < PAGE_SIZE) {
                break;
            }
        }
        long estimated = modulo == null ? matched : matched * modulo;
        return new Estimate(estimated, modulo != null, scanned, (System.nanoTime() - started) / 1_000_000);
    }

    /**
     * @param sampleSize users evaluated
     */
    public record Estimate(long estimatedCount, boolean sampled, int sampleSize, long elapsedMs) {
    }
}
