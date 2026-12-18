package com.engineeringwithspringboot.showcase.scalingreads.visitors;

import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.LockSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

/**
 * Plays a run: one virtual thread per visitor. A browser couldn't do this: it opens about six connections per host. In a
 * stream every visitor comes when it is due, whether or not the ones before have been answered, as people do.
 */
@Component
class Visitors {

    private static final Logger log = LoggerFactory.getLogger(Visitors.class);
    private static final int KEPT = 20;
    private static final int OTHER_PRODUCTS = 500;
    /** More than the app takes at once; further visitors would only fill this process's memory. */
    private static final int WAITING_AT_MOST = 600;
    private static final long SECOND = 1_000_000_000L;

    record Product(long version) {
    }

    record Served(String from, int copy, String answeredBy) {
    }

    /** The answer to a read: a page, or a problem with a code. */
    record Page(Product product, Served served, String code, String detail) {
    }

    /** The answer to a review. */
    record Reviewed(Long version, String code, String detail) {
    }

    record Category(String slug) {
    }

    record Row(long id) {
    }

    record Rows(List<Row> products) {
    }

    private final RestClient app;
    private final Map<UUID, Run> runs = new LinkedHashMap<>();

    Visitors(RestClient.Builder builder, HttpClientSettings settings, @Value("${visitors.app-url}") String appUrl) {
        this.app = builder.baseUrl(appUrl)
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk()
                        .withExecutor(Executors.newVirtualThreadPerTaskExecutor())
                        .withHttpClientCustomizer(http -> http.version(HttpClient.Version.HTTP_1_1))
                        .build(settings))
                .build();
    }

    synchronized Run start(NewRun what) {
        if (runs.values().stream().anyMatch(run -> !run.done())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "a run is in progress; wait for it to finish");
        }
        var others = what.stream() && what.share() < 100 ? otherProducts(what.productId()) : List.<Long>of();
        var run = new Run(what);
        runs.put(run.id, run);
        if (runs.size() > KEPT) {
            runs.remove(runs.keySet().iterator().next());
        }
        Thread.ofVirtual().name("run-" + run.id).start(() -> play(run, what, others));
        return run;
    }

    synchronized Run run(UUID id) {
        var run = runs.get(id);
        if (run == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no run " + id);
        }
        return run;
    }

    private void play(Run run, NewRun what, List<Long> others) {
        try {
            if (what.stream()) {
                stream(run, what, others);
            } else {
                atOnce(run, what);
            }
        } finally {
            run.finished();
        }
        var view = run.view();
        log.info("run {} ({}, product {}): {} visitors were told {}; {} of {} reviews confirmed; {} pages older than a confirmed review",
                run.id, what.scenario(), what.productId(), view.answered(), view.told(), view.reviewsConfirmed(), view.reviews(),
                view.olderThanConfirmed());
    }

    private void atOnce(Run run, NewRun what) {
        try (var visitors = Executors.newVirtualThreadPerTaskExecutor()) {
            var doors = new CountDownLatch(1);
            for (int i = 0; i < what.visitors(); i++) {
                visitors.submit(() -> {
                    doors.await();
                    read(run, what.productId(), true);
                    return null;
                });
            }
            doors.countDown();
        }
    }

    private void stream(Run run, NewRun what, List<Long> others) {
        var places = new Semaphore(WAITING_AT_MOST);
        try (var visitors = Executors.newVirtualThreadPerTaskExecutor()) {
            long start = System.nanoTime();
            visitors.submit(() -> reviews(run, what, start));
            for (int i = 0; i < what.reads(); i++) {
                LockSupport.parkNanos(start + i * SECOND / what.readsPerSecond() - System.nanoTime());
                boolean theProduct = ThreadLocalRandom.current().nextInt(100) < what.share() || others.isEmpty();
                long product = theProduct ? what.productId() : others.get(ThreadLocalRandom.current().nextInt(others.size()));
                if (!places.tryAcquire()) {
                    run.refused("error", "not sent: " + WAITING_AT_MOST + " visitors were waiting already");
                    continue;
                }
                visitors.submit(() -> {
                    try {
                        read(run, product, theProduct);
                    } finally {
                        places.release();
                    }
                });
            }
        }
    }

    private void read(Run run, long product, boolean theProduct) {
        long confirmed = run.confirmed();
        try {
            var page = app.get().uri("/api/products/{id}", product)
                    .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON)
                    .retrieve().onStatus(status -> true, (request, response) -> { })     // a refusal is an answer
                    .body(Page.class);
            if (page == null) {
                run.refused("error", "an empty answer");
            } else if (page.served() != null) {
                run.told(new Run.Answer(page.served().from(), page.served().copy(), page.product().version(),
                        page.served().answeredBy()), confirmed, theProduct);
            } else {
                run.refused("busy".equals(page.code()) ? "busy" : "error", page.code() + ": " + page.detail());
            }
        } catch (RestClientException e) {
            run.refused("error", "no answer: " + e.getMostSpecificCause().getClass().getSimpleName());
        }
    }

    /** Somebody new each time, one after the other, evenly over the run. */
    private void reviews(Run run, NewRun what, long start) {
        for (int i = 0; i < what.reviews(); i++) {
            LockSupport.parkNanos(start + what.reviewEverySeconds() * (2 * i + 1) * SECOND / 2 - System.nanoTime());
            var name = "visitor-" + run.id.toString().substring(0, 8) + "-" + (i + 1);
            try {
                var saved = app.put().uri("/api/products/{id}/reviews/{shopper}", what.productId(), name)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON)
                        .body(Map.of("rating", 1 + i % 5, "comment", "Saw it in the paper."))
                        .retrieve().onStatus(status -> true, (request, response) -> { })
                        .body(Reviewed.class);
                if (saved == null) {
                    run.wrong("review: an empty answer");
                } else if (saved.version() != null) {
                    run.reviewConfirmed(saved.version());
                } else {
                    run.wrong("review: " + saved.code() + ": " + saved.detail());
                }
            } catch (RestClientException e) {
                run.wrong("review: no answer: " + e.getMostSpecificCause().getClass().getSimpleName());
            }
        }
    }

    /** From the lists of every category, so this doesn't open a single product's page. */
    private List<Long> otherProducts(long not) {
        try {
            var found = new ArrayList<Long>();
            for (var category : app.get().uri("/api/categories").retrieve().body(Category[].class)) {
                app.get().uri("/api/products?category={slug}&limit=100", category.slug()).retrieve().body(Rows.class).products()
                        .stream().map(Row::id).filter(id -> id != not).forEach(found::add);
            }
            return found.subList(0, Math.min(OTHER_PRODUCTS, found.size()));
        } catch (RestClientException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "can't read the lists from the app");
        }
    }
}
