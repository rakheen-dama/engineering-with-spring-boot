package com.engineeringwithspringboot.showcase.youtube.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** More requests at once than the limit: the ones too many are refused before anything else, and places come back. */
@TestPropertySource(properties = "API_MAX_CONCURRENT_REQUESTS=3")
class BusyTest extends EdgeTest {

    @Test
    void oneTooManyIsRefusedAndNothingBehindHearsOfIt() throws Exception {
        var arrived = new CountDownLatch(3);
        var release = new CountDownLatch(1);
        SERVICES.answer(Services.VIDEO, exchange -> {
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
                var working = IntStream.range(0, 3)
                        .mapToObj(i -> threads.submit(() -> send(request("POST", "/api/uploads", MARA)))).toList();
                assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();

                var refused = send(request("POST", "/api/uploads", MARA));
                assertThat(refused.statusCode()).isEqualTo(503);
                assertThat(refused.body()).contains("\"code\":\"busy\"").doesNotContain("\"service\"");
                assertThat(refused.headers().firstValue("Retry-After")).hasValue("1");
                assertThat(SERVICES.received).hasSize(3);

                release.countDown();
                for (var one : working) {
                    assertThat(one.get(10, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
                }
            } finally {
                release.countDown();
            }
        }
        assertThat(send(request("POST", "/api/uploads", MARA)).statusCode()).isEqualTo(200);
    }
}
