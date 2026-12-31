package com.engineeringwithspringboot.showcase.uber.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import java.net.http.HttpResponse;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** A service that has stopped answering may hold its share of the gateway's places and no more: the others go on. */
@TestPropertySource(properties = {"API_MAX_CONCURRENT_REQUESTS=60", "API_MAX_REQUESTS_PER_SERVICE=5"})
class FrozenServiceTest extends EdgeTest {

    /** Forty pages of the dispatcher's ask, and location-service has frozen. */
    @Test
    void itsOwnCallersAreRefusedAndTheOthersAreServed() throws Exception {
        var arrived = new CountDownLatch(5);
        var release = new CountDownLatch(1);
        SERVICES.answer(Services.LOCATION, exchange -> {
            arrived.countDown();
            await(release);
            Services.json(exchange, 200, "{}");
        });
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var answers = new ExecutorCompletionService<HttpResponse<String>>(threads);
                IntStream.range(0, 40).forEach(i -> answers.submit(() -> get(DRIVERS, GWEN)));

                for (int i = 0; i < 35; i++) {                              // before anybody lets go
                    var refused = answers.poll(10, TimeUnit.SECONDS).get();
                    assertThat(refused.statusCode()).isEqualTo(503);
                    assertThat(refused.body()).contains("\"code\":\"busy\"", "\"service\":\"location-service\"");
                    assertThat(refused.headers().firstValue("Retry-After")).hasValue("1");
                }
                assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(get("/api/docs/location-service", null).statusCode()).as("every route counts").isEqualTo(503);
                assertThat(SERVICES.received).as("it heard of no other").hasSize(5);

                for (int i = 0; i < 20; i++) {
                    assertThat(get("/api/rides", BEN).statusCode()).isEqualTo(200);
                    assertThat(get("/api/city", GWEN).statusCode()).isEqualTo(200);
                }
                assertThat(get("/", null).statusCode()).isEqualTo(200);

                release.countDown();
                for (int i = 0; i < 5; i++) {
                    assertThat(answers.poll(10, TimeUnit.SECONDS).get().statusCode()).isEqualTo(200);
                }
            } finally {
                release.countDown();
            }
        }
        assertThat(get(DRIVERS, GWEN).statusCode()).as("the places came back").isEqualTo(200);
    }

    @Test
    void aFailureGivesThePlaceBack() {
        SERVICES.answer(Services.RIDE, HttpExchange::close);
        for (int i = 0; i < 12; i++) {
            assertThat(get("/api/rides", BEN).statusCode()).isEqualTo(502);
        }
        SERVICES.answer(Services.RIDE, exchange -> Services.answer(exchange, 200, "text/html", "<p>"));
        for (int i = 0; i < 12; i++) {
            assertThat(get("/api/docs/ride-service", null).statusCode()).isEqualTo(502);
        }
        for (int i = 0; i < 12; i++) {
            assertThat(get("/api/rides", null).statusCode()).as("refused before it took one").isEqualTo(401);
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
