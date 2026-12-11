package com.engineeringwithspringboot.contention;

import com.engineeringwithspringboot.contention.support.TransactionRetrier;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Reads {@code contention.retries} for one strategy, so a race's summary can show what it cost in retries. */
public final class Retries {

    private Retries() {
    }

    public static Map<String, Long> byReason(MeterRegistry meters, String strategy) {
        var counts = new TreeMap<String, Long>();
        meters.find(TransactionRetrier.RETRIES).tag("strategy", strategy).counters()
                .forEach(counter -> counts.put(counter.getId().getTag("reason"), (long) counter.count()));
        return counts;
    }

    /** e.g. {@code "serialization-failure=812"}; empty if nothing was retried in between. */
    public static String since(Map<String, Long> before, Map<String, Long> after) {
        return after.entrySet().stream()
                .filter(e -> e.getValue() > before.getOrDefault(e.getKey(), 0L))
                .map(e -> e.getKey() + "=" + (e.getValue() - before.getOrDefault(e.getKey(), 0L)))
                .collect(Collectors.joining(" "));
    }
}
