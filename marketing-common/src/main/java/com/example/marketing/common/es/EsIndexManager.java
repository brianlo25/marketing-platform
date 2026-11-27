package com.example.marketing.common.es;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.indices.update_aliases.Action;
import com.example.marketing.common.lock.JobLock;
import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Index and alias lifecycle (docs/design/06-es-index.md section 0.3, ADR-0008):
 * <ul>
 *   <li>{@link #ensure}: alias missing → create {@code <alias>_v<N>} with the alias; alias on an older mapping
 *       version → create the new index, {@code _reindex}, switch the alias atomically, delete the old index. Runs
 *       under a distributed lock so only one replica does it.</li>
 *   <li>Rebuild: {@link #beginRebuild} creates the target index behind {@code <alias>_rebuild} (writers then
 *       write to both), {@link #completeRebuild} switches the alias atomically.</li>
 *   <li>{@link #writeTargets}: indices behind the alias and the rebuild alias, cached briefly.</li>
 * </ul>
 */
public class EsIndexManager {

    private static final Logger log = LoggerFactory.getLogger(EsIndexManager.class);

    private final ElasticsearchClient client;
    private final Map<String, EsIndexDefinition> definitions;
    private final JobLock jobLock;
    private final String lockPrefix;
    private final EsProperties properties;
    private final Clock clock;
    private final Set<String> ensured = ConcurrentHashMap.newKeySet();
    private final Map<String, Targets> targets = new ConcurrentHashMap<>();

    /**
     * @param jobLock    {@code null} when the service has no Redisson; then {@link #ensure} runs unlocked
     * @param lockPrefix e.g. {@code mkt:audience:lock}
     */
    public EsIndexManager(ElasticsearchClient client, Collection<EsIndexDefinition> definitions, JobLock jobLock,
                          String lockPrefix, EsProperties properties, Clock clock) {
        this.client = client;
        Map<String, EsIndexDefinition> byAlias = new LinkedHashMap<>();
        definitions.forEach(definition -> byAlias.put(definition.alias(), definition));
        this.definitions = Map.copyOf(byAlias);
        this.jobLock = jobLock;
        this.lockPrefix = lockPrefix;
        this.properties = properties;
        this.clock = clock;
    }

    public Collection<EsIndexDefinition> definitions() {
        return definitions.values();
    }

    public EsIndexDefinition definition(String alias) {
        EsIndexDefinition definition = definitions.get(alias);
        if (definition == null) {
            throw new IllegalArgumentException("Unknown index alias " + alias);
        }
        return definition;
    }

    public boolean knows(String alias) {
        return definitions.containsKey(alias);
    }

    public String lockKey(String kind, String alias) {
        return lockPrefix + ":" + kind + ":" + alias;
    }

    /**
     * Makes sure every index exists; failures are logged and retried on first use.
     */
    public void ensureAll() {
        for (EsIndexDefinition definition : definitions.values()) {
            try {
                ensure(definition.alias());
            } catch (RuntimeException e) {
                log.warn("Elasticsearch index {} is not ready yet: {}", definition.alias(), e.toString());
            }
        }
    }

    /**
     * Creates or upgrades the index behind {@code alias} once per process.
     */
    public void ensure(String alias) {
        if (ensured.contains(alias)) {
            return;
        }
        EsIndexDefinition definition = definition(alias);
        if (jobLock == null) {
            doEnsure(definition);
        } else if (!jobLock.runExclusive(lockKey("es-index", alias), () -> doEnsure(definition))) {
            waitForCurrentVersion(definition);
        }
        ensured.add(alias);
    }

    private void doEnsure(EsIndexDefinition definition) {
        String alias = definition.alias();
        Set<String> current = indicesOf(alias);
        if (current.isEmpty()) {
            String index = definition.physicalIndex();
            if (exists(index)) {
                updateAliases(List.of(add(index, alias)));
            } else {
                create(definition, index, alias);
            }
            log.info("Created Elasticsearch index {} with alias {}", index, alias);
            return;
        }
        int currentVersion = current.stream().map(i -> EsIndexNames.versionOf(alias, i)).filter(OptionalInt::isPresent)
                .mapToInt(OptionalInt::getAsInt).max().orElse(0);
        if (currentVersion == definition.version()) {
            return;
        }
        if (currentVersion > definition.version()) {
            log.warn("Index alias {} points to mapping v{}, newer than this build (v{}); leaving it as is", alias,
                    currentVersion, definition.version());
            return;
        }
        String target = definition.physicalIndex();
        if (exists(target)) {
            delete(target);
        }
        create(definition, target, null);
        try {
            for (String source : current) {
                client.reindex(r -> r.source(s -> s.index(source)).dest(d -> d.index(target))
                        .waitForCompletion(true).refresh(true));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Reindex into " + target + " failed", e);
        }
        List<Action> actions = new ArrayList<>();
        current.forEach(index -> actions.add(remove(index, alias)));
        actions.add(add(target, alias));
        updateAliases(actions);
        current.forEach(this::delete);
        targets.remove(alias);
        log.info("Upgraded index alias {} from mapping v{} to v{} ({})", alias, currentVersion,
                definition.version(), target);
    }

    private void waitForCurrentVersion(EsIndexDefinition definition) {
        Instant deadline = clock.instant().plus(properties.ensureWait());
        while (clock.instant().isBefore(deadline)) {
            boolean ready = indicesOf(definition.alias()).stream()
                    .map(i -> EsIndexNames.versionOf(definition.alias(), i))
                    .anyMatch(v -> v.isPresent() && v.getAsInt() >= definition.version());
            if (ready) {
                return;
            }
            sleep(500);
        }
        throw new IllegalStateException("Index " + definition.alias() + " was not created by another replica");
    }

    /**
     * Indices a writer must write to: the alias and, during a rebuild, the rebuild target.
     */
    public Set<String> writeTargets(String alias) {
        ensure(alias);
        Instant now = clock.instant();
        Targets cached = targets.get(alias);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.indices();
        }
        Set<String> indices = new LinkedHashSet<>(indicesOf(alias));
        indices.addAll(indicesOf(EsIndexNames.rebuildAlias(alias)));
        if (indices.isEmpty()) {
            ensured.remove(alias);
            throw new IllegalStateException("Index alias " + alias + " does not exist");
        }
        Set<String> result = Set.copyOf(indices);
        targets.put(alias, new Targets(result, now.plus(properties.writeTargetCacheTtl())));
        return result;
    }

    /**
     * Creates the rebuild target ({@code refresh_interval: -1}) behind {@code <alias>_rebuild}.
     */
    public String beginRebuild(String alias) {
        EsIndexDefinition definition = definition(alias);
        ensure(alias);
        String index = EsIndexNames.rebuild(alias, definition.version(), clock.instant());
        create(definition, index, definition.rebuildAlias());
        putRefreshInterval(index, "-1");
        targets.remove(alias);
        return index;
    }

    /**
     * Restores refresh, switches the alias to {@code index} atomically and deletes the previous indices.
     */
    public void completeRebuild(String alias, String index) {
        EsIndexDefinition definition = definition(alias);
        putRefreshInterval(index, definition.refreshInterval());
        try {
            client.indices().refresh(r -> r.index(index));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Set<String> previous = indicesOf(alias);
        List<Action> actions = new ArrayList<>();
        previous.forEach(old -> actions.add(remove(old, alias)));
        actions.add(add(index, alias));
        actions.add(remove(index, definition.rebuildAlias()));
        updateAliases(actions);
        previous.stream().filter(old -> !old.equals(index)).forEach(this::delete);
        targets.remove(alias);
    }

    /**
     * Deletes rebuild targets left by an interrupted or failed rebuild.
     */
    public void discardRebuilds(String alias) {
        indicesOf(EsIndexNames.rebuildAlias(alias)).stream().filter(index -> !indicesOf(alias).contains(index))
                .forEach(this::delete);
        targets.remove(alias);
    }

    public void discard(String index) {
        if (exists(index)) {
            delete(index);
        }
    }

    /**
     * Current state of an alias for the admin API.
     */
    public IndexState state(String alias) {
        EsIndexDefinition definition = definition(alias);
        Set<String> live = indicesOf(alias);
        Set<String> rebuilding = indicesOf(EsIndexNames.rebuildAlias(alias));
        long documents = 0;
        if (!live.isEmpty()) {
            try {
                documents = client.count(c -> c.index(alias)).count();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return new IndexState(alias, definition.version(), List.copyOf(live), List.copyOf(rebuilding), documents);
    }

    Set<String> indicesOf(String alias) {
        try {
            if (!client.indices().existsAlias(e -> e.name(alias)).value()) {
                return Set.of();
            }
            return new LinkedHashSet<>(client.indices().getAlias(g -> g.name(alias)).result().keySet());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private boolean exists(String index) {
        try {
            return client.indices().exists(e -> e.index(index)).value();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void create(EsIndexDefinition definition, String index, String alias) {
        try {
            client.indices().create(c -> {
                c.withJson(new StringReader(definition.body())).index(index);
                if (alias != null) {
                    c.aliases(alias, a -> a);
                }
                return c;
            });
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create index " + index, e);
        }
    }

    private void putRefreshInterval(String index, String interval) {
        try {
            client.indices().putSettings(p -> p.index(index).settings(s -> s.refreshInterval(t -> t.time(interval))));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void updateAliases(List<Action> actions) {
        try {
            client.indices().updateAliases(u -> u.actions(actions));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void delete(String index) {
        try {
            client.indices().delete(d -> d.index(index));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Action add(String index, String alias) {
        return Action.of(a -> a.add(add -> add.index(index).alias(alias)));
    }

    private static Action remove(String index, String alias) {
        return Action.of(a -> a.remove(remove -> remove.index(index).alias(alias)));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private record Targets(Set<String> indices, Instant expiresAt) {
    }

    /**
     * @param indices    indices behind the alias
     * @param rebuilding rebuild targets in progress
     */
    public record IndexState(String alias, int mappingVersion, List<String> indices, List<String> rebuilding,
                             long documents) {
    }
}
