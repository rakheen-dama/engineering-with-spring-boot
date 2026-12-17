package com.engineeringwithspringboot.showcase.webhooks.delivery.pipeline;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A delivery's attempts in order, with the gaps made explicit. A worker records an attempt only once it has its
 * outcome, so an attempt whose worker died (a crash, a kill) leaves no row; the attempt counter still counted it.
 * The gaps come from the attempt numbers: each run (the first, and one per replay, which starts again at 1) numbers
 * its attempts 1, 2, 3, ...; a missing number is an attempt with no result, or the one in flight now.
 */
public final class Timeline {

    public enum Kind { RESULT, NO_RESULT, IN_FLIGHT }

    /** @param run 1 for the first run, 2 after the first replay, ... */
    public record Entry(int run, int attempt, Kind kind, DeliveryViews.Attempt result, String note) {
    }

    private Timeline() {
    }

    static List<Entry> of(List<DeliveryViews.Attempt> log, int attempts, String status, Instant leaseUntil,
                          Instant now) {
        var entries = new ArrayList<Entry>();
        int run = 1;
        int last = 0;
        for (var row : log) {
            if (row.attempt() <= last) {
                run++;
                last = 0;
            }
            for (int missing = last + 1; missing < row.attempt(); missing++) {
                entries.add(noResult(run, missing));
            }
            entries.add(new Entry(run, row.attempt(), Kind.RESULT, row, null));
            last = row.attempt();
        }
        if (attempts < last) {
            run++;          // replayed: the counter started again, and this run has no results yet
            last = 0;
        }
        for (int missing = last + 1; missing <= attempts; missing++) {
            boolean current = missing == attempts && status.equals("IN_FLIGHT")
                    && leaseUntil != null && leaseUntil.isAfter(now);
            entries.add(current ? new Entry(run, missing, Kind.IN_FLIGHT, null, "in flight")
                    : noResult(run, missing));
        }
        return entries;
    }

    private static Entry noResult(int run, int attempt) {
        return new Entry(run, attempt, Kind.NO_RESULT, null,
                "no result recorded (the worker stopped; its lease expired)");
    }
}
