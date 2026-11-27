package com.example.marketing.common.es;

import java.time.Instant;
import java.util.Optional;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/common/EsRebuildJobMapper.xml}; also the default {@link EsRebuildJobStore}.
 */
public interface EsRebuildJobMapper {

    int insertJob(EsRebuildJob job);

    EsRebuildJob selectById(@Param("id") long id);

    EsRebuildJob selectAlive(@Param("alias") String alias, @Param("aliveAfter") Instant aliveAfter);

    int updateTarget(@Param("id") long id, @Param("targetIndex") String targetIndex, @Param("now") Instant now);

    int updateProgress(@Param("id") long id, @Param("processed") long processed, @Param("now") Instant now);

    int updateFinished(@Param("id") long id, @Param("status") String status, @Param("processed") Long processed,
                       @Param("error") String error, @Param("now") Instant now);

    int failRunning(@Param("alias") String alias, @Param("currentId") long currentId, @Param("now") Instant now);

    /**
     * Adapts this mapper to {@link EsRebuildJobStore}.
     */
    static EsRebuildJobStore store(EsRebuildJobMapper mapper) {
        return new EsRebuildJobStore() {
            @Override
            public void insert(EsRebuildJob job) {
                mapper.insertJob(job);
            }

            @Override
            public Optional<EsRebuildJob> findById(long id) {
                return Optional.ofNullable(mapper.selectById(id));
            }

            @Override
            public Optional<EsRebuildJob> findAlive(String alias, Instant aliveAfter) {
                return Optional.ofNullable(mapper.selectAlive(alias, aliveAfter));
            }

            @Override
            public void target(long id, String targetIndex, Instant now) {
                mapper.updateTarget(id, targetIndex, now);
            }

            @Override
            public void progress(long id, long processed, Instant now) {
                mapper.updateProgress(id, processed, now);
            }

            @Override
            public void complete(long id, long processed, Instant now) {
                mapper.updateFinished(id, EsRebuildJob.COMPLETED, processed, null, now);
            }

            @Override
            public void fail(long id, String error, Instant now) {
                String message = error == null ? null : error.substring(0, Math.min(error.length(), 1000));
                mapper.updateFinished(id, EsRebuildJob.FAILED, null, message, now);
            }

            @Override
            public int failOthers(String alias, long currentId, Instant now) {
                return mapper.failRunning(alias, currentId, now);
            }
        };
    }
}
