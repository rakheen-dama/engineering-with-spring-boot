package com.engineeringwithspringboot.strava.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.strava.systemtests.support.Service;
import com.engineeringwithspringboot.strava.systemtests.support.SystemTest;
import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.http.HttpMethod;

/**
 * A service is deployed anew. The gateway still holds connections to the old instance; none of the requests that come
 * next may be sent into one of them, as nothing at the gateway would send it again.
 */
class GatewayRestartTest extends SystemTest {

    private static final int AT_ONCE = 16;

    @RepeatedTest(3)
    void theFirstRequestsAfterARestartAreAnswered() throws Exception {
        assertThat(statuses()).as("before").containsOnly(404);          // ada isn't live: live-service's own answer
        system.stop(Service.LIVE);
        system.start(Service.LIVE);
        assertThat(statuses()).as("right after").containsOnly(404);
    }

    private ArrayList<Integer> statuses() throws Exception {
        var statuses = new ArrayList<Integer>();
        try (var readers = Executors.newVirtualThreadPerTaskExecutor()) {
            var requests = new ArrayList<Callable<Integer>>();
            for (int i = 0; i < AT_ONCE; i++) {
                requests.add(() -> api.call(HttpMethod.GET, "ada", "/v1/athletes/ada/live", null).status());
            }
            for (var answer : readers.invokeAll(requests)) {
                statuses.add(answer.get());
            }
        }
        return statuses;
    }
}
