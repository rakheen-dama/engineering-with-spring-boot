package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** A service that has stopped answering may hold its share of the gateway's places and no more: the others go on. */
@TestPropertySource(properties = {"API_MAX_CONCURRENT_REQUESTS=6", "API_MAX_REQUESTS_PER_SERVICE=3"})
class OneStalledServiceTest extends EdgeTest {

    @Test
    void itsOwnCallersAreRefusedAndTheOthersAreServed() throws Exception {
        var arrived = new CountDownLatch(3);
        var release = new CountDownLatch(1);
        SERVICES.answer("funding-service", exchange -> {
            arrived.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            Services.json(exchange, 200, "{}");
        });
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            try {
                var held = IntStream.range(0, 3)
                        .mapToObj(i -> threads.submit(() -> send(request("POST", "/api/cash-outs", ADA)))).toList();
                assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();

                // another route to the same service, and the network's events, count too
                for (var refused : java.util.List.of(get("/api/top-ups", ADA), send(request("POST", "/webhooks/payments", null)))) {
                    assertThat(refused.statusCode()).isEqualTo(503);
                    assertThat(refused.body()).contains("\"code\":\"busy\"", "\"service\":\"funding-service\"");
                    assertThat(refused.headers().firstValue("Retry-After")).hasValue("1");
                }
                assertThat(SERVICES.received).as("it heard of none of them").hasSize(3);
                assertThat(get("/api/wallet", ADA).statusCode()).isEqualTo(200);

                release.countDown();
                for (var one : held) {
                    assertThat(one.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
                }
            } finally {
                release.countDown();
            }
        }
        assertThat(get("/api/top-ups", ADA).statusCode()).as("the places came back").isEqualTo(200);
    }
}
