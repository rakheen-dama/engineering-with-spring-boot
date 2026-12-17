package com.engineeringwithspringboot.topk.counter;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/** What counter-service has done, as {@code GET /internal/stats} reports it. */
@Component
public class Stats {

    private final AtomicLong viewsApplied = new AtomicLong();
    private final AtomicLong rowsWritten = new AtomicLong();
    private final AtomicLong flushes = new AtomicLong();
    private final AtomicLong requestComputations = new AtomicLong();
    private final AtomicLong publishComputations = new AtomicLong();
    private final Map<Integer, Long> applied = new ConcurrentHashMap<>();

    public void flushed(long views, long rows, Map<Integer, Long> offsets) {
        viewsApplied.addAndGet(views);
        rowsWritten.addAndGet(rows);
        flushes.incrementAndGet();
        offsets.forEach((p, o) -> applied.merge(p, o, Math::max));
    }

    /** The consumer starts a partition at {@code offset} (stored, or Kafka's committed position). */
    public void positioned(int partition, long offset) {
        applied.put(partition, offset);
    }

    /** Every view before {@code offset} on the partition is written (the consumer is idle there). */
    public void reached(int partition, long offset) {
        applied.merge(partition, offset, Math::max);
    }

    public void computed(boolean byRequest) {
        (byRequest ? requestComputations : publishComputations).incrementAndGet();
    }

    public Map<String, Object> report() {
        return Map.of(
                "viewsApplied", viewsApplied.get(),
                "rowsWritten", rowsWritten.get(),
                "flushes", flushes.get(),
                "computations", Map.of("request", requestComputations.get(), "publish", publishComputations.get()),
                "applied", new TreeMap<>(applied));
    }
}
