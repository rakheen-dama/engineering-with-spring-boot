package com.engineeringwithspringboot.scalingwrites.asynccommit;

import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import com.engineeringwithspringboot.scalingwrites.split.SplitEngagementStrategy;
import java.util.function.LongFunction;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 4b: let the database do the batching. The same writes as {@code split}, but each
 * transaction turns off {@code synchronous_commit} first.
 *
 * <p>COMMIT then returns as soon as the commit record is in Postgres's WAL buffers, without
 * waiting for the WAL to reach disk. The WAL writer writes and flushes those buffers in the
 * background, every {@code wal_writer_delay}: one fsync for many commits (group commit).
 *
 * <p>Cost: the client is told "stored" before the like is durable. If the server crashes,
 * the commits that had not been flushed yet are gone. The database stays consistent: they
 * vanish whole, as if they had never run.
 */
@Component("async-commit")
public class AsyncCommitEngagementStrategy implements EngagementStrategy {

    private final SplitEngagementStrategy split;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public AsyncCommitEngagementStrategy(SplitEngagementStrategy split, JdbcClient jdbc, TransactionTemplate tx) {
        this.split = split;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @Override
    public WriteResult like(long postId) {
        return withoutWaitingForDisk(split::like, postId);
    }

    @Override
    public WriteResult view(long postId) {
        return withoutWaitingForDisk(split::view, postId);
    }

    @Override
    public long likes(long postId) {
        return split.likes(postId);
    }

    @Override
    public long views(long postId) {
        return split.views(postId);
    }

    private WriteResult withoutWaitingForDisk(LongFunction<WriteResult> write, long postId) {
        return tx.execute(_ -> {
            // LOCAL: only this transaction; the pooled connection keeps its default afterwards.
            jdbc.sql("SET LOCAL synchronous_commit = off").update();
            return write.apply(postId);
        });
    }
}
