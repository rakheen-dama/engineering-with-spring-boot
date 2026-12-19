package com.engineeringwithspringboot.newsfeed.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.IntStream;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.http.HttpMethod;

/**
 * post-service is deployed anew. The gateway and feed-service still hold connections to the old instance; none of the
 * next requests may be sent into one of them, as nothing would send it again.
 */
class GatewayRestartTest extends SystemTest {

    @RepeatedTest(3)
    void theFirstRequestsAfterARestartAreAnswered() {
        assertThat(statuses()).as("before").containsOnly(200, 201);
        system.stop(Service.POSTS);
        system.start(Service.POSTS);
        assertThat(statuses()).as("right after").containsOnly(200, 201);
    }

    private Queue<Integer> statuses() {
        var statuses = new ConcurrentLinkedQueue<Integer>();
        atOnce(IntStream.range(0, 32).boxed().toList(), i -> statuses.add(i % 2 == 0 ? api.tryPost("bob", "b" + i).status()
                : api.call(HttpMethod.GET, "ada", "/feed", null).status()));
        return statuses;
    }
}
