package com.engineeringwithspringboot.showcase.scalingreads.visitors;

import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * One run and what its visitors have been told so far. Written by their threads, read by the API.
 *
 * <p>The question that matters most: was anybody shown a page older than a review that had already been confirmed? Each
 * visitor notes the newest confirmed version when it asks, and compares it with the version it is given.
 */
final class Run {

    /** @param from what the app said about where the page came from: {@code cache}, {@code waited}, {@code rebuilt} */
    record Answer(String from, int copy, long version, String instance) {
    }

    /**
     * @param told                how many visitors got which answer
     * @param copies              for pages from the cache: how many came from which copy
     * @param versions            of the one product: how many were shown which version
     * @param instances           how many were answered by which instance of the app
     * @param olderThanConfirmed  pages older than a review that was already confirmed when the visitor asked
     * @param errors              what went wrong, and how often
     */
    record View(UUID id, String scenario, long productId, int reads, boolean done, int answered, Map<String, Integer> told,
                Map<Integer, Integer> copies, Map<Long, Integer> versions, Map<String, Integer> instances, int reviews,
                int reviewsConfirmed, int olderThanConfirmed, Map<String, Integer> errors, Instant startedAt, Instant finishedAt) {
    }

    final UUID id = UUID.randomUUID();
    private final NewRun what;
    private final Instant startedAt = Instant.now();
    private final Map<String, Integer> told = new TreeMap<>(Map.of("cache", 0, "waited", 0, "rebuilt", 0, "busy", 0, "error", 0));
    private final Map<Integer, Integer> copies = new TreeMap<>();
    private final Map<Long, Integer> versions = new TreeMap<>();
    private final Map<String, Integer> instances = new TreeMap<>();
    private final Map<String, Integer> errors = new TreeMap<>();
    private long confirmed;
    private int reviewsConfirmed;
    private int older;
    private Instant finishedAt;

    Run(NewRun what) {
        this.what = what;
    }

    /** The newest version of the product that somebody has been told is saved. */
    synchronized long confirmed() {
        return confirmed;
    }

    /** @param confirmedBefore {@link #confirmed()} when this visitor asked; 0 for one of the other products */
    synchronized void told(Answer answer, long confirmedBefore, boolean theProduct) {
        told.merge(answer.from(), 1, Integer::sum);
        instances.merge(answer.instance(), 1, Integer::sum);
        if (answer.from().equals("cache")) {
            copies.merge(answer.copy(), 1, Integer::sum);
        }
        if (theProduct) {
            versions.merge(answer.version(), 1, Integer::sum);
            if (answer.version() < confirmedBefore) {
                older++;
            }
        }
    }

    /** @param answer {@code busy} or {@code error} */
    synchronized void refused(String answer, String why) {
        told.merge(answer, 1, Integer::sum);
        if (answer.equals("error")) {
            wrong(why);
        }
    }

    synchronized void reviewConfirmed(long version) {
        confirmed = Math.max(confirmed, version);
        reviewsConfirmed++;
    }

    synchronized void wrong(String what) {
        errors.merge(errors.size() < 20 || errors.containsKey(what) ? what : "others", 1, Integer::sum);
    }

    synchronized void finished() {
        finishedAt = Instant.now();
    }

    synchronized boolean done() {
        return finishedAt != null;
    }

    synchronized View view() {
        return new View(id, what.scenario(), what.productId(), what.reads(), done(),
                told.values().stream().mapToInt(Integer::intValue).sum(), new TreeMap<>(told), new TreeMap<>(copies),
                new TreeMap<>(versions), new TreeMap<>(instances), what.reviews(), reviewsConfirmed, older, new TreeMap<>(errors),
                startedAt, finishedAt);
    }
}
