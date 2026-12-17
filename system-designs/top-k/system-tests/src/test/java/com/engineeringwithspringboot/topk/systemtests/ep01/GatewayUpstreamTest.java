package com.engineeringwithspringboot.topk.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.topk.systemtests.support.HeldMisses;
import com.engineeringwithspringboot.topk.systemtests.support.Service;
import com.engineeringwithspringboot.topk.systemtests.support.SystemTest;
import com.engineeringwithspringboot.topk.systemtests.support.SystemUnderTest;
import java.time.Duration;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

/**
 * When the gateway can't get an answer from the service behind it, it says which failure it was: 504 when the
 * service was too slow (the gateway's read timeout), 502 when it couldn't be reached. Never 500, which would say the
 * gateway itself is broken. (A burst of new connections that overflowed topk-service's accept queue once showed up
 * as 500s: README, "Reads".)
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class GatewayUpstreamTest extends SystemTest {

    private final HeldMisses misses = new HeldMisses(Duration.ofSeconds(3));

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.GATEWAY, "spring.http.clients.read-timeout", "1s")
                .set(Service.TOPK, "topk.reads", "cache-aside")
                .bean(Service.TOPK, misses);
    }

    @Test
    @Order(1)
    void aServiceTooSlowToAnswerIsAGatewayTimeout() {
        misses.arm(2);                                   // one reader: held 3 s at its miss, past the 1 s timeout
        var response = api.topK("day", 5);
        assertThat(response.status()).as("%s", response.body()).isEqualTo(504);
    }

    @Test
    @Order(2)
    void aServiceThatIsDownIsABadGateway() {
        system.stop(Service.TOPK);
        var response = api.topK("day", 5);
        assertThat(response.status()).as("%s", response.body()).isEqualTo(502);
    }
}
