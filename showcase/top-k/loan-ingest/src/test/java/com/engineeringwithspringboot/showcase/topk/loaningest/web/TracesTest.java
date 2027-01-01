package com.engineeringwithspringboot.showcase.topk.loaningest.web;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.App;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Passes;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpRequest.BodyPublishers;
import java.time.Duration;
import java.util.HexFormat;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;

/** A loan carries the trace of its request to loan-counter, and what leaves for Jaeger is what desks asked for, without their passes. */
class TracesTest {

    private static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";

    private final StringBuffer received = new StringBuffer();              // protobuf has its texts as they are

    @Test
    void theRequestsTraceGoesOnAndNoSecretDoes() throws Exception {
        var jaeger = jaeger();
        try (var app = new App("KAFKA_BOOTSTRAP_SERVERS=" + Kafka.shared().address(), "management.tracing.export.enabled=true", "TRACING_SAMPLING=0.0",
                "OTLP_TRACES_ENDPOINT=http://127.0.0.1:" + jaeger.getAddress().getPort() + "/v1/traces").awaitReady()) {
            var title = App.titles(1)[0];
            var pass = Passes.of("desk-01");
            var reply = app.send(app.request("/v1/loans").header("Authorization", "Bearer " + pass).header("Idempotency-Key", "k")
                    .header("Content-Type", "application/json").header("traceparent", "00-" + TRACE + "-00f067aa0ba902b7-01")
                    .POST(BodyPublishers.ofString(App.loans(title))));
            assertThat(reply.status()).isEqualTo(202);
            var record = Kafka.shared().committed("loans").stream().filter(r -> r.key().equals(title)).findFirst().orElseThrow();
            assertThat(Kafka.header(record, "traceparent")).matches("00-" + TRACE + "-[0-9a-f]{16}-01").doesNotContain("00f067aa0ba902b7");

            await("the request's span").atMost(Duration.ofSeconds(30)).until(() -> received.indexOf("/v1/loans") >= 0);
            assertThat(received).contains(new String(HexFormat.of().parseHex(TRACE), ISO_8859_1));
            assertThat(received.toString().toLowerCase()).doesNotContain(pass.substring(8).toLowerCase(), App.TOKEN, "authorization", "/actuator", "task ");

            var other = App.titles(1)[0];
            assertThat(app.handIn("desk-01", "k", other).status()).isEqualTo(202);
            assertThat(Kafka.shared().committed("loans").stream().filter(r -> r.key().equals(other)).map(r -> Kafka.header(r, "traceparent")))
                    .as("not sampled").singleElement().satisfies(trace -> assertThat(trace).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-00"));
        } finally {
            jaeger.stop(0);
        }
    }

    private HttpServer jaeger() throws IOException {
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/traces", exchange -> {
            var body = exchange.getRequestBody().readAllBytes();
            if ("gzip".equals(exchange.getRequestHeaders().getFirst("Content-Encoding"))) {
                body = new GZIPInputStream(new ByteArrayInputStream(body)).readAllBytes();
            }
            received.append(new String(body, ISO_8859_1));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        return server;
    }
}
