package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.rule.CandidateSearch;
import com.example.marketing.audience.domain.rule.CompiledRule;
import com.example.marketing.audience.domain.rule.RawRuleNode;
import com.example.marketing.audience.domain.rule.RuleEvaluator;
import com.example.marketing.audience.domain.rule.UserFacts;
import com.example.marketing.audience.domain.rule.UserFactsLoader;
import com.example.marketing.common.time.BusinessClock;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Size estimate of an unsaved rule tree (PRD AUD-009, 6.9.7; ADR-0009; docs/design/03-api.md section 2.2).
 *
 * <ul>
 *   <li>Elasticsearch: an exact translation returns the candidate count. Otherwise up to
 *       {@link #FULL_EVALUATION_LIMIT} candidates are all evaluated on MySQL facts (exact); above that a random
 *       sample of {@link #ES_SAMPLE} candidates gives the hit rate and {@code candidates × rate} is returned.</li>
 *   <li>Elasticsearch unavailable: MySQL, counting every user up to {@link #FULL_SCAN_LIMIT} users, otherwise
 *       about {@link #SAMPLE_TARGET} users with {@code MOD(user_id, k) = 0}, scaled by {@code k}.</li>
 * </ul>
 */
@Service
public class EstimateService {

    static final int FULL_EVALUATION_LIMIT = 10_000;
    static final int ES_SAMPLE = 2_000;
    static final int FULL_SCAN_LIMIT = 200_000;
    static final int SAMPLE_TARGET = 20_000;
    static final int PAGE_SIZE = 1000;
    private static final Logger log = LoggerFactory.getLogger(EstimateService.class);

    private final RuleTrees ruleTrees;
    private final UserFactsLoader factsLoader;
    private final CandidateSearch candidates;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public EstimateService(RuleTrees ruleTrees, UserFactsLoader factsLoader, CandidateSearch candidates,
                           MeterRegistry meterRegistry, Clock clock) {
        this.ruleTrees = ruleTrees;
        this.factsLoader = factsLoader;
        this.candidates = candidates;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    public Estimate estimate(RawRuleNode ruleTree) {
        long started = System.nanoTime();
        CompiledRule rule = ruleTrees.compileNew(ruleTree);
        Instant now = clock.instant();
        try {
            return fromCandidates(rule, now, started);
        } catch (CandidateSearch.CandidateSearchUnavailableException e) {
            log.warn("Estimate: Elasticsearch unavailable, using MySQL: {}", e.getMessage());
            meterRegistry.counter("mkt_es_fallback_total", "index", "mkt_user_profile", "operation", "estimate")
                    .increment();
            return fromMySql(rule, now, started);
        }
    }

    private Estimate fromCandidates(CompiledRule rule, Instant now, long started) {
        CandidateSearch.Count count = candidates.count(rule.root(), now);
        if (count.exact()) {
            return new Estimate(count.candidates(), true, Source.ES, count.candidates(), 0, elapsed(started));
        }
        LocalDate today = BusinessClock.bizDate(now);
        if (count.candidates() <= FULL_EVALUATION_LIMIT) {
            long matched = 0;
            int evaluated = 0;
            try (CandidateSearch.Scan scan = candidates.open(rule.root(), now)) {
                List<Long> page;
                while (!(page = scan.next(PAGE_SIZE)).isEmpty()) {
                    matched += matches(rule, factsLoader.load(page, rule.needs(), today).values(), now);
                    evaluated += page.size();
                }
            }
            return new Estimate(matched, true, Source.ES, count.candidates(), evaluated, elapsed(started));
        }
        List<Long> sample = candidates.sample(rule.root(), now, ES_SAMPLE);
        long matched = 0;
        for (int from = 0; from < sample.size(); from += PAGE_SIZE) {
            List<Long> page = sample.subList(from, Math.min(sample.size(), from + PAGE_SIZE));
            matched += matches(rule, factsLoader.load(new ArrayList<>(page), rule.needs(), today).values(), now);
        }
        long estimated = sample.isEmpty() ? 0 : Math.round(count.candidates() * (matched / (double) sample.size()));
        return new Estimate(estimated, false, Source.ES, count.candidates(), sample.size(), elapsed(started));
    }

    private Estimate fromMySql(CompiledRule rule, Instant now, long started) {
        int users = factsLoader.countUsers();
        Integer modulo = users > FULL_SCAN_LIMIT ? (int) Math.ceil(users / (double) SAMPLE_TARGET) : null;
        LocalDate today = BusinessClock.bizDate(now);
        long cursor = 0;
        int scanned = 0;
        long matched = 0;
        while (true) {
            List<UserFacts> page = factsLoader.page(cursor, PAGE_SIZE, rule.needs(), modulo, today);
            if (page.isEmpty()) {
                break;
            }
            matched += matches(rule, page, now);
            scanned += page.size();
            cursor = page.get(page.size() - 1).userId();
            if (page.size() < PAGE_SIZE) {
                break;
            }
        }
        long estimated = modulo == null ? matched : matched * modulo;
        return new Estimate(estimated, modulo == null, Source.MYSQL, users, scanned, elapsed(started));
    }

    private static long matches(CompiledRule rule, Collection<UserFacts> facts, Instant now) {
        return facts.stream().filter(f -> RuleEvaluator.matches(rule.root(), f, now)).count();
    }

    private static long elapsed(long started) {
        return (System.nanoTime() - started) / 1_000_000;
    }

    public enum Source {
        ES,
        MYSQL
    }

    /**
     * @param exact          the count is exact for the data the source holds
     * @param candidateCount ES candidates, or the number of users for {@link Source#MYSQL}
     * @param sampleSize     users evaluated on MySQL facts
     */
    public record Estimate(long estimatedCount, boolean exact, Source source, long candidateCount, int sampleSize,
                           long elapsedMs) {
    }
}
