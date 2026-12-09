package com.engineeringwithspringboot.kafka.queues;

import com.engineeringwithspringboot.kafka.parcels.ParcelScan;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Episode 8: prints a delivery label for a scan. Printing takes a while (20 ms here, standing in for a
 * label printer or a PDF renderer): this is the work being shared, not a trick to cause a race.
 * Counts what each worker printed, so a test can see who did the work.
 */
public class LabelPrinter {

    static final Duration PRINT_TIME = Duration.ofMillis(20);

    private final Map<String, AtomicInteger> printedBy = new ConcurrentHashMap<>();
    private final Set<String> printed = ConcurrentHashMap.newKeySet();

    /** @throws RuntimeException for a record that is not a scan: it will never print */
    void print(String worker, String value) throws InterruptedException {
        printedBy.computeIfAbsent(worker, w -> new AtomicInteger());
        var scan = ParcelScan.fromJson(value);
        Thread.sleep(PRINT_TIME);
        printed.add(scan.eventId());
        printedBy.get(worker).incrementAndGet();
    }

    void register(String worker) {
        printedBy.computeIfAbsent(worker, w -> new AtomicInteger());
    }

    public Map<String, Integer> printedPerWorker() {
        var result = new java.util.TreeMap<String, Integer>();
        printedBy.forEach((w, n) -> result.put(w, n.get()));
        return result;
    }

    public int labelsPrinted() {
        return printed.size();
    }
}
