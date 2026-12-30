package com.engineeringwithspringboot.jobscheduler.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.Node.Service;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemTest;
import com.engineeringwithspringboot.jobscheduler.systemtests.support.SystemUnderTest;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** The gateway passes on a limited number of requests at once. Somebody who sends theirs slowly mustn't hold a place. */
class SlowSenderTest extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.nodes(Node.SCHEDULE, Node.GATEWAY).set(Service.GATEWAY, "gateway.in-flight", 1);
    }

    @Test
    void aBodyThatNeverComesHoldsNobodyUp() throws IOException {
        var gateway = system.uri(Node.GATEWAY);
        try (var slow = new Socket(gateway.getHost(), gateway.getPort())) {
            slow.getOutputStream().write("""
                    POST /v1/jobs HTTP/1.1\r
                    Host: gateway\r
                    X-User-Id: slow\r
                    Content-Type: application/json\r
                    Content-Length: 100\r
                    \r
                    {""".getBytes(StandardCharsets.US_ASCII));
            slow.getOutputStream().flush();
            sleep(Duration.ofSeconds(1));                                          // it has arrived by now

            assertThat(api.call(HttpMethod.GET, "ada", "/v1/runs", null).status()).isEqualTo(200);
        }
    }
}
