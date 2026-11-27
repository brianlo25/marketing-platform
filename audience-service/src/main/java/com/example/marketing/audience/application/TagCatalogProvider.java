package com.example.marketing.audience.application;

import com.example.marketing.audience.domain.tag.TagCatalog;
import com.example.marketing.audience.domain.tag.TagRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * Tag definitions for compiling rules. The matching path uses a copy refreshed every 30 seconds: stored versions
 * only use values that stay valid (ENUM options can only be appended), so a slightly old catalog evaluates the
 * same way. Validation of new rule trees always reads the current definitions.
 */
@Component
public class TagCatalogProvider {

    static final Duration LOCAL_TTL = Duration.ofSeconds(30);

    private final TagRepository tags;
    private final Clock clock;
    private volatile Cached cached;

    public TagCatalogProvider(TagRepository tags, Clock clock) {
        this.tags = tags;
        this.clock = clock;
    }

    public TagCatalog current() {
        TagCatalog catalog = new TagCatalog(tags.findAll());
        cached = new Cached(catalog, clock.instant().plus(LOCAL_TTL));
        return catalog;
    }

    public TagCatalog cached() {
        Cached current = cached;
        if (current == null || clock.instant().isAfter(current.expiresAt())) {
            return current();
        }
        return current.catalog();
    }

    public void invalidate() {
        cached = null;
    }

    private record Cached(TagCatalog catalog, Instant expiresAt) {
    }
}
