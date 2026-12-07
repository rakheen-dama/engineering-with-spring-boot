package com.engineeringwithspringboot.scalingwrites.batch;

import com.engineeringwithspringboot.scalingwrites.batch.CounterDeltas.SlotKey;
import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.MetricsReader;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch.Moment;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch.SimulatedCrashException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 4, the tempting version: add up likes in memory, flush every 100 ms.
 *
 * <p>It batches beautifully: one UPDATE per post per flush. But the app is now the only place
 * an acknowledged like exists until the next flush. If the process dies in between, those
 * likes are gone, and we already told the clients "accepted".
 */
@Component("batch-memory")
public class BatchMemoryStrategy implements EngagementStrategy {

    private static final Logger log = LoggerFactory.getLogger(BatchMemoryStrategy.class);

    private final Map<Long, Long> likes = new ConcurrentHashMap<>();
    private final Map<Long, Long> views = new ConcurrentHashMap<>();
    private final CounterWriter writer;
    private final MetricsReader reader;
    private final TransactionTemplate tx;
    private final CrashSwitch crashes;

    public BatchMemoryStrategy(CounterWriter writer, MetricsReader reader, TransactionTemplate tx,
                               CrashSwitch crashes) {
        this.writer = writer;
        this.reader = reader;
        this.tx = tx;
        this.crashes = crashes;
    }

    @Override
    public WriteResult like(long postId) {
        likes.merge(postId, 1L, Long::sum);
        return WriteResult.ACCEPTED;
    }

    @Override
    public WriteResult view(long postId) {
        views.merge(postId, 1L, Long::sum);
        return WriteResult.ACCEPTED;
    }

    @Override
    public long likes(long postId) {
        return reader.likes(postId);
    }

    @Override
    public long views(long postId) {
        return reader.views(postId);
    }

    @Scheduled(fixedDelayString = "${scalingwrites.batch.memory-flush-interval-ms:100}")
    void flush() {
        var deltas = new CounterDeltas();
        drain(likes).forEach((post, n) -> deltas.like(post, SlotKey.NO_SLOT, n));
        drain(views).forEach(deltas::view);
        if (deltas.isEmpty()) return;
        try {
            crashes.maybeCrash("batch-memory", Moment.BEFORE_COMMIT);
            tx.executeWithoutResult(_ -> writer.apply(deltas));
            crashes.maybeCrash("batch-memory", Moment.AFTER_COMMIT);
        } catch (SimulatedCrashException e) {
            log.warn("{}: {} acknowledged events existed only in memory", e.getMessage(), deltas.events());
        }
    }

    /** Takes each key out atomically: a like that lands after the remove starts a new entry. */
    private static Map<Long, Long> drain(Map<Long, Long> buffer) {
        var drained = new java.util.HashMap<Long, Long>();
        for (var post : buffer.keySet()) {
            var n = buffer.remove(post);
            if (n != null) drained.put(post, n);
        }
        return drained;
    }
}
