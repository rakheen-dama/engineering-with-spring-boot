package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** As shipped: the board gives up after 2 s, a desk's request after 5, and neither waits for the other's limit. */
class ReadTimeoutsTest extends EdgeTest {

    private record Ended(HttpResponse<String> answer, Duration after) {
    }

    @Test
    void eachServiceHasItsOwn() throws Exception {
        var release = new CountDownLatch(1);
        for (var service : Services.ROUTED) {
            SERVICES.answer(service, exchange -> {
                try {
                    release.await(20, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
            });
        }
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var asked = List.of(request("GET", BOARD), request("POST", LOANS), request("GET", DEMO)).stream().map(request -> threads.submit(() -> {
                    long began = System.nanoTime();
                    return new Ended(send(request), Duration.ofNanos(System.nanoTime() - began));
                })).toList();

                assertTimedOut(asked.get(0).get(20, TimeUnit.SECONDS), "top-titles", 2);
                assertTimedOut(asked.get(1).get(20, TimeUnit.SECONDS), "loan-ingest", 5);
                assertTimedOut(asked.get(2).get(20, TimeUnit.SECONDS), "desks", 5);
            } finally {
                release.countDown();
            }
        }
    }

    private static void assertTimedOut(Ended ended, String service, int seconds) {
        assertRefused(ended.answer(), 504, "upstream-timeout");
        assertThat(ended.answer().body()).contains("\"service\":\"" + service + "\"");
        assertThat(ended.after()).as(service).isBetween(Duration.ofMillis(seconds * 1000 - 50), Duration.ofMillis(seconds * 1000 + 1_900));
    }
}
