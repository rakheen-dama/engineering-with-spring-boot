package com.engineeringwithspringboot.showcase.contention.crowd;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** One run and what its buyers have been told so far. Written by the buyers' threads, read by the API. */
final class Run {

    /**
     * @param answer {@code held}, {@code taken}, {@code sold-out}, {@code limit-reached} or {@code error}
     * @param seats  the seats this buyer holds
     * @param paid   whether the payment went through; null: didn't try
     * @param detail what the app said when it said no
     */
    record Buyer(String name, String answer, List<String> seats, int standing, UUID orderId, Boolean paid, int tickets,
                 String detail) {
    }

    /** @param told how many buyers got which answer */
    record View(UUID id, String scenario, long eventId, int buyers, boolean done, Map<String, Integer> told, int paid,
                int paymentsRefused, int tickets, Instant startedAt, Instant finishedAt, List<Buyer> results) {
    }

    final UUID id = UUID.randomUUID();
    private final NewRun what;
    private final Instant startedAt = Instant.now();
    private final List<Buyer> results = new ArrayList<>();
    private Instant finishedAt;

    Run(NewRun what) {
        this.what = what;
    }

    synchronized void told(Buyer buyer) {
        results.add(buyer);
    }

    synchronized void finished() {
        finishedAt = Instant.now();
    }

    synchronized boolean done() {
        return finishedAt != null;
    }

    synchronized View view() {
        var told = new TreeMap<String, Integer>(Map.of("held", 0, "taken", 0, "sold-out", 0, "limit-reached", 0, "error", 0));
        results.forEach(b -> told.merge(b.answer(), 1, Integer::sum));
        return new View(id, what.scenario(), what.eventId(), what.buyers(), finishedAt != null, told,
                (int) results.stream().filter(b -> Boolean.TRUE.equals(b.paid())).count(),
                (int) results.stream().filter(b -> Boolean.FALSE.equals(b.paid())).count(),
                results.stream().mapToInt(Buyer::tickets).sum(), startedAt, finishedAt, List.copyOf(results));
    }
}
