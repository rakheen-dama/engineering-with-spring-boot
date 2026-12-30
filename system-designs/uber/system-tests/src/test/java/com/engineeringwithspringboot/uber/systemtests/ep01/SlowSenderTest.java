package com.engineeringwithspringboot.uber.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.uber.city.Place;
import com.engineeringwithspringboot.uber.systemtests.support.Service;
import com.engineeringwithspringboot.uber.systemtests.support.SystemTest;
import com.engineeringwithspringboot.uber.systemtests.support.SystemUnderTest;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** The gateway passes on a limited number of requests at once. Somebody who sends theirs slowly mustn't hold a place. */
class SlowSenderTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        // The timeout ends a slow request too, after 5 s. Longer than others wait for a place, so that a held one is a 503.
        system.set(Service.GATEWAY, "gateway.in-flight", 1).set(Service.GATEWAY, "spring.http.clients.read-timeout", "20s");
    }

    @Test
    void aBodyThatNeverComesHoldsNobodyUp() throws IOException, InterruptedException {
        var gateway = system.uri(Service.GATEWAY);
        try (var slow = new Socket(gateway.getHost(), gateway.getPort())) {
            slow.getOutputStream().write("""
                    POST /v1/fares HTTP/1.1\r
                    Host: gateway\r
                    X-User-Id: slow\r
                    Content-Type: application/json\r
                    Content-Length: 100\r
                    \r
                    {""".getBytes(StandardCharsets.US_ASCII));
            slow.getOutputStream().flush();
            Thread.sleep(1_000);                                                   // it has arrived by now

            var fare = api.call(HttpMethod.POST, "ada", "/v1/fares", Map.of("pickup", CENTRE,
                    "destination", new Place(CENTRE.lat() + 0.05, CENTRE.lng())));
            assertThat(fare.status()).isBetween(200, 299);
        }
    }
}
