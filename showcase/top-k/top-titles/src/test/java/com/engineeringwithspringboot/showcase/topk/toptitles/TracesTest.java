package com.engineeringwithspringboot.showcase.topk.toptitles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.App;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;

/** What Jaeger gets: a request's span in its caller's trace, failed if the answer was a 5xx; nothing of probes and jobs, and no token. */
class TracesTest {

    @Test
    void whatSomebodyAskedFor() throws IOException {
        List<String> received = new CopyOnWriteArrayList<>();
        var jaeger = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        jaeger.createContext("/", exchange -> {
            var body = exchange.getRequestBody().readAllBytes();
            if ("gzip".equals(exchange.getRequestHeaders().getFirst("Content-Encoding"))) {
                body = new GZIPInputStream(new ByteArrayInputStream(body)).readAllBytes();
            }
            received.add(new String(body, StandardCharsets.ISO_8859_1));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        jaeger.start();
        try (var app = new App("management.tracing.export.enabled=true", "TRACING_SAMPLING=1.0",
                "OTLP_TRACES_ENDPOINT=http://127.0.0.1:" + jaeger.getAddress().getPort() + "/v1/traces")) {
            app.ready();
            App.isProblem(app.api.send("GET", App.TOKEN, "/v1/board/today", null,
                    "traceparent", "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"), 503, "figures-unavailable");
            await().atMost(Duration.ofSeconds(20)).until(() -> String.join("", received).contains("/v1/board/{window}"));
        } finally {
            jaeger.stop(0);
        }
        var all = String.join("", received);
        var trace = new String(new byte[] {0x0a, (byte) 0xf7, 0x65, 0x19, 0x16, (byte) 0xcd, 0x43, (byte) 0xdd, (byte) 0x84, 0x48, (byte) 0xeb,
                0x21, 0x1c, (byte) 0x80, 0x31, (byte) 0x9c}, StandardCharsets.ISO_8859_1);
        assertThat(all).contains(trace).contains("exception").doesNotContain("actuator", "tasks.scheduled", App.TOKEN);
    }
}
