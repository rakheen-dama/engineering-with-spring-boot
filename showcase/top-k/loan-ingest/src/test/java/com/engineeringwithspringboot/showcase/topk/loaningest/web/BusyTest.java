package com.engineeringwithspringboot.showcase.topk.loaningest.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.App;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Passes;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

/** Too many at once: one more is refused before its body is read, and before anybody asks who it is. */
class BusyTest {

    @Test
    void oneMoreThanTheLimit() throws Exception {
        try (var app = new App("API_MAX_CONCURRENT_REQUESTS=3")) {
            var slow = new ArrayList<Socket>();
            try {
                for (int i = 0; i < 3; i++) {
                    var socket = new Socket("127.0.0.1", app.port());
                    slow.add(socket);
                    socket.getOutputStream().write(("POST /v1/loans HTTP/1.1\r\nHost: x\r\nX-Caller-Token: " + App.TOKEN + "\r\nAuthorization: Bearer "
                            + Passes.of("desk-01") + "\r\nIdempotency-Key: k\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n{")
                            .getBytes(StandardCharsets.US_ASCII));
                }
                await().atMost(Duration.ofSeconds(10)).until(() -> app.send(app.request("/v1/loans")).status() == 503);
                var refused = app.send(app.request("/v1/loans"));
                assertThat(refused.code()).isEqualTo("busy");
                assertThat(refused.headers().firstValue("Retry-After")).hasValue("1");
                assertThat(app.manage("/actuator/health/liveness").statusCode()).as("on its own port").isEqualTo(200);
            } finally {
                for (var socket : slow) {
                    socket.close();
                }
            }
            await("their places are free again").atMost(Duration.ofSeconds(10)).until(() -> app.send(app.request("/v1/loans")).status() == 401);
        }
    }
}
