package com.example.marketing.common.es;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.common.lock.JobLock;
import com.example.marketing.common.security.AdminPrincipal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Full rebuild of an index from MySQL (docs/design/06-es-index.md section 0.5): create the target behind the
 * rebuild alias, wait until every writer also writes there, copy MySQL page by page, then switch the alias. One
 * rebuild per index at a time (distributed lock); a job interrupted by a crash is marked FAILED and its target
 * deleted by the next rebuild.
 */
public class EsRebuildService {

    private static final Logger log = LoggerFactory.getLogger(EsRebuildService.class);

    private final EsIndexManager indices;
    private final EsDocumentWriter writer;
    private final Map<String, EsRebuildSource> sources;
    private final EsRebuildJobStore store;
    private final JobLock jobLock;
    private final IdGenerator idGenerator;
    private final Executor executor;
    private final EsProperties properties;
    private final Clock clock;

    public EsRebuildService(EsIndexManager indices, EsDocumentWriter writer, Collection<EsRebuildSource> sources,
                            EsRebuildJobStore store, JobLock jobLock, IdGenerator idGenerator, Executor executor,
                            EsProperties properties, Clock clock) {
        this.indices = indices;
        this.writer = writer;
        Map<String, EsRebuildSource> byAlias = new LinkedHashMap<>();
        sources.forEach(source -> byAlias.put(source.alias(), source));
        this.sources = Map.copyOf(byAlias);
        this.store = store;
        this.jobLock = jobLock;
        this.idGenerator = idGenerator;
        this.executor = executor;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Starts a rebuild in the background.
     *
     * @throws BizException {@code ES_INDEX_NOT_FOUND} for an alias of another service,
     *                      {@code ES_REBUILD_RUNNING} if a rebuild of the alias is running
     */
    public EsRebuildJob start(String alias, AdminPrincipal admin) {
        if (!indices.knows(alias) || !sources.containsKey(alias)) {
            throw new BizException(CommonErrorCode.ES_INDEX_NOT_FOUND, "Unknown index " + alias);
        }
        Instant now = now();
        if (store.findAlive(alias, now.minus(properties.rebuildStaleAfter())).isPresent()) {
            throw new BizException(CommonErrorCode.ES_REBUILD_RUNNING);
        }
        EsRebuildJob job = new EsRebuildJob();
        job.setId(idGenerator.nextId());
        job.setIndexAlias(alias);
        job.setStatus(EsRebuildJob.RUNNING);
        job.setCreatedBy(admin.adminId());
        job.setHeartbeatAt(now);
        job.setStartedAt(now);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        store.insert(job);
        executor.execute(() -> runLocked(job.getId(), alias));
        return job;
    }

    public EsRebuildJob get(long id) {
        return store.findById(id).orElseThrow(() -> new BizException(CommonErrorCode.ES_REBUILD_JOB_NOT_FOUND));
    }

    /**
     * Runs a rebuild in the calling thread (tests, and the background task of {@link #start}).
     */
    public void runLocked(long jobId, String alias) {
        boolean ran = jobLock.runExclusive(indices.lockKey("es-rebuild", alias), () -> run(jobId, alias));
        if (!ran) {
            store.fail(jobId, "another rebuild of " + alias + " holds the lock", now());
        }
    }

    private void run(long jobId, String alias) {
        String target = null;
        long processed = 0;
        try {
            store.failOthers(alias, jobId, now());
            indices.discardRebuilds(alias);
            target = indices.beginRebuild(alias);
            store.target(jobId, target, now());
            Thread.sleep(properties.rebuildStartDelay().toMillis());
            EsRebuildSource source = sources.get(alias);
            Long cursor = null;
            do {
                EsRebuildSource.Page page = source.page(cursor, properties.rebuildBatchSize());
                writer.writeIndex(target, page.documents());
                processed += page.documents().size();
                store.progress(jobId, processed, now());
                cursor = page.next();
            } while (cursor != null);
            indices.completeRebuild(alias, target);
            store.complete(jobId, processed, now());
            log.info("Rebuilt index {} into {} with {} documents", alias, target, processed);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            failed(jobId, target, e);
        } catch (RuntimeException e) {
            failed(jobId, target, e);
        }
    }

    private void failed(long jobId, String target, Exception cause) {
        log.error("Rebuild job {} failed", jobId, cause);
        if (target != null) {
            try {
                indices.discard(target);
            } catch (RuntimeException e) {
                log.warn("Cannot delete rebuild target {}", target, e);
            }
        }
        store.fail(jobId, cause.getClass().getSimpleName() + ": " + cause.getMessage(), now());
    }

    /**
     * Stops the background thread (bean destroy).
     */
    public void close() {
        if (executor instanceof java.util.concurrent.ExecutorService service) {
            service.shutdownNow();
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
