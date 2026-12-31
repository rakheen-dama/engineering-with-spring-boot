package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * As shipped: 120 requests at once for handing in, 120 for the board and 20 for the stand-in, each counted apart. One more is
 * refused before anything else, and whoever has frozen takes nobody else's places.
 */
class BusyTest extends EdgeTest {

    @ParameterizedTest
    @CsvSource({"loan-ingest, POST, /v1/loans, 120", "top-titles, GET, /v1/board/ever, 120", "desks, GET, /api/demo/desks, 20"})
    void eachHasItsOwnPlaces(String frozen, String method, String path, int places) throws Exception {
        var arrived = new CountDownLatch(places);
        var release = new CountDownLatch(1);
        SERVICES.answer(frozen, exchange -> {
            arrived.countDown();
            await(release);
            Services.json(exchange, 200, "{}");
        });
        Supplier<HttpRequest.Builder> asked = () -> request(method, path);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var answers = new ExecutorCompletionService<HttpResponse<String>>(threads);
                IntStream.range(0, places).forEach(i -> answers.submit(() -> send(asked.get())));
                assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();

                for (int i = 0; i < 5; i++) {
                    var refused = send(asked.get());
                    assertRefused(refused, 503, "busy");
                    assertThat(refused.body()).contains("\"service\":\"" + frozen + "\"");
                    assertThat(refused.headers().firstValue("Retry-After")).hasValue("1");
                    assertThat(refused.headers().firstValue("Cache-Control")).hasValue("no-store");
                }
                assertThat(get("/api/docs/" + frozen).statusCode()).as("every route counts").isEqualTo(503);
                assertThat(SERVICES.received).as("it heard of no other").hasSize(places);

                for (var other : new String[] {"POST /v1/loans", "GET /v1/board/ever", "GET /api/demo/desks", "GET /", "GET /api/meta"}) {
                    if (!other.endsWith(path)) {
                        assertThat(send(request(other.split(" ")[0], other.split(" ")[1])).statusCode()).as(other).isEqualTo(200);
                    }
                }
                release.countDown();
                for (int i = 0; i < places; i++) {
                    assertThat(answers.poll(10, TimeUnit.SECONDS).get().statusCode()).isEqualTo(200);
                }
            } finally {
                release.countDown();
            }
        }
        assertThat(send(asked.get()).statusCode()).as("the places came back").isEqualTo(200);
    }

    /** More often than the stand-in has places. */
    @Test
    void aFailureGivesThePlaceBack() {
        SERVICES.answer(Services.DESKS, HttpExchange::close);
        for (int i = 0; i < 25; i++) {
            assertThat(get(DEMO).statusCode()).isEqualTo(502);
        }
        SERVICES.answer(Services.DESKS, exchange -> Services.answer(exchange, 200, "text/html", "<p>"));
        for (int i = 0; i < 25; i++) {
            assertThat(get("/api/docs/desks").statusCode()).isEqualTo(502);
        }
    }

    private static void await(CountDownLatch release) {
        try {
            release.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
