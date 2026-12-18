package com.engineeringwithspringboot.showcase.dashboard.exec;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * Every command the dashboard ran, newest first, for the "Behind the scenes" panel: actions one row each, the probes of
 * one state reading collapsed into one row. Only argv, exit codes and durations: no output, no environment.
 */
@Component
public class CommandLog {

    public record Run(String command, Integer exitCode, long durationMs, boolean timedOut) {
    }

    public record Entry(long id, Instant at, String kind, String actionId, List<Run> runs) {
    }

    private static final int KEEP = 100;
    private final Deque<Entry> entries = new ArrayDeque<>();
    private final AtomicLong ids = new AtomicLong();

    public synchronized void record(String kind, String actionId, List<Run> runs) {
        entries.addFirst(new Entry(ids.incrementAndGet(), Instant.now(), kind, actionId, List.copyOf(runs)));
        while (entries.size() > KEEP) {
            entries.removeLast();
        }
    }

    public synchronized List<Entry> recent() {
        return List.copyOf(entries);
    }
}
