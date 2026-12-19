package com.engineeringwithspringboot.newsfeed.systemtests.measure;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemUnderTest;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Episode 3: what a page of 20 costs, by the number of accounts followed. Each of them has posted once. */
@Tag("measurement")
abstract class PageSweep extends SystemTest {

    abstract String build();

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.build", build()).set(Service.FEED, "feed.roles", build().equals("on-read") ? "api"
                : "api,worker");
    }

    @Test
    void sweep() throws IOException {
        var table = new Table("accounts followed", "option", "DynamoDB requests", "read units", "median ms");
        for (int n : List.of(10, 100, 1_000, 5_000)) {
            var reader = "reader-" + n;
            var authors = IntStream.range(0, n).mapToObj(i -> "author-" + n + "-" + i).toList();
            try (var seed = new Seed(system)) {
                seed.follow(List.of(reader), authors);
            }
            api.feed(reader);                                     // active from here on
            for (int i = 0; i < Math.max(1, 30 / n); i++) {
                atOnce(authors, author -> post(author, "hello"));
            }
            if (build().equals("precomputed")) {
                awaitWorkers();
            }
            IntStream.range(0, 20).forEach(i -> api.feed(reader));          // a warm JVM

            var requests = system.requests();
            double units = system.readUnits();
            var times = new ArrayList<Long>();
            for (int i = 0; i < 20; i++) {
                long start = System.nanoTime();
                assertThat(api.feed(reader)).hasSize(20);
                times.add(System.nanoTime() - start);
            }
            times.sort(null);
            table.row(n, build(), system.requestsSince(requests).values().stream().mapToLong(Long::longValue).sum() / 20.0,
                    "%.1f".formatted((system.readUnits() - units) / 20),
                    "%.1f".formatted(Duration.ofNanos(times.get(10)).toNanos() / 1e6));
        }
        table.write("page-" + build());
    }
}
