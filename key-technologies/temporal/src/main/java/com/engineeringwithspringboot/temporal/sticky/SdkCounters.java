package com.engineeringwithspringboot.temporal.sticky;

import com.uber.m3.tally.Buckets;
import com.uber.m3.tally.Capabilities;
import com.uber.m3.tally.CapableOf;
import com.uber.m3.tally.StatsReporter;
import com.uber.m3.util.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Keeps the Temporal SDK's own counters in memory (names from {@code io.temporal.worker.MetricsType},
 * e.g. {@code temporal_sticky_cache_hit}). The SDK reports through Tally, which it already depends
 * on; production apps plug in a Micrometer or Prometheus reporter instead.
 */
public class SdkCounters implements StatsReporter {

    public static final String CACHE_HIT = "temporal_sticky_cache_hit";
    public static final String CACHE_MISS = "temporal_sticky_cache_miss";
    public static final String FORCED_EVICTION = "temporal_sticky_cache_total_forced_eviction";

    private final Map<String, AtomicLong> counters = new ConcurrentHashMap<>();

    public long get(String name) {
        var counter = counters.get(name);
        return counter == null ? 0 : counter.get();
    }

    public Map<String, Long> snapshot() {
        return Map.of(CACHE_HIT, get(CACHE_HIT), CACHE_MISS, get(CACHE_MISS), FORCED_EVICTION, get(FORCED_EVICTION));
    }

    @Override
    public void reportCounter(String name, Map<String, String> tags, long value) {
        counters.computeIfAbsent(name, n -> new AtomicLong()).addAndGet(value);
    }

    @Override
    public void reportGauge(String name, Map<String, String> tags, double value) {
    }

    @Override
    public void reportTimer(String name, Map<String, String> tags, Duration interval) {
    }

    @Override
    @SuppressWarnings({"rawtypes", "deprecation"}) // Tally's interface takes the raw, deprecated type
    public void reportHistogramValueSamples(String name, Map<String, String> tags, Buckets buckets,
                                            double bucketLowerBound, double bucketUpperBound, long samples) {
    }

    @Override
    @SuppressWarnings({"rawtypes", "deprecation"})
    public void reportHistogramDurationSamples(String name, Map<String, String> tags, Buckets buckets,
                                               Duration bucketLowerBound, Duration bucketUpperBound, long samples) {
    }

    @Override
    public Capabilities capabilities() {
        return CapableOf.REPORTING;
    }

    @Override
    public void flush() {
    }

    @Override
    public void close() {
    }
}
