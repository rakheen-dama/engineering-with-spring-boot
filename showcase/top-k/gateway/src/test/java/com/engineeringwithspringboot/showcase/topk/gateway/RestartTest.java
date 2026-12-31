package com.engineeringwithspringboot.showcase.topk.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;

/**
 * A service is deployed anew while the gateway still holds connections to the old instance. None of the requests that come
 * next may be sent into one of them: nothing at the gateway would send it again.
 */
class RestartTest extends EdgeTest {

    private static final int AT_ONCE = 16;

    @RepeatedTest(3)
    void theFirstRequestsAfterARestartAreAnswered() throws Exception {
        assertThat(statuses()).as("before").containsOnly(200);
        SERVICES.restart(Services.TITLES);
        assertThat(statuses()).as("right after").containsOnly(200);
    }

    private List<Integer> statuses() throws Exception {
        var together = new CyclicBarrier(AT_ONCE);
        SERVICES.answer(Services.TITLES, exchange -> {          // all at once, so each has a connection of its own
            try {
                together.await(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                // some never arrived: their own answers say so
            }
            Services.json(exchange, 200, "{}");
        });
        var statuses = new ArrayList<Integer>();
        try (var readers = Executors.newVirtualThreadPerTaskExecutor()) {
            var requests = new ArrayList<Callable<Integer>>();
            for (int i = 0; i < AT_ONCE; i++) {
                requests.add(() -> get(BOARD).statusCode());
            }
            for (var answer : readers.invokeAll(requests)) {
                statuses.add(answer.get());
            }
        }
        return statuses;
    }
}
