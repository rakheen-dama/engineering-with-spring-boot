package com.engineeringwithspringboot.showcase.webhooks.delivery.egress;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * Review of #63: the timeout bounded each read, not the attempt. An endpoint that answers one byte at a time, each
 * within the read timeout, held its worker for as long as it kept going (past the delivery's lease, and with enough
 * such endpoints, every worker). The timeout is the whole attempt's deadline now: connection, headers and body.
 */
class OutboundHttpTest {

    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/trickle", exchange -> {
            exchange.sendResponseHeaders(200, 0);       // chunked: the body never says how long it is
            try (var out = exchange.getResponseBody()) {
                for (int i = 0; i < 100; i++) {         // one byte every 100 ms for 10 s: each read is quick
                    out.write('x');
                    out.flush();
                    Thread.sleep(100);
                }
            } catch (IOException | InterruptedException e) {
                // the client gave up: expected
            }
        });
        server.createContext("/ok", exchange -> {
            var body = "fine".getBytes(UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private RestClient client() {
        return OutboundHttp.client(SystemDefaultDnsResolver.INSTANCE, Duration.ofSeconds(1), 4);
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    @Test
    void anEndpointThatTricklesItsAnswerIsCutOffAtTheTimeout() {
        long t0 = System.nanoTime();

        assertThatThrownBy(() -> client().post().uri(uri("/trickle")).body("{}")
                .exchange((request, response) -> response.getBody().readAllBytes()))
                .isInstanceOf(RuntimeException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - t0)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void aQuickAnswerIsUnaffectedAndTheClientStaysUsable() {
        for (int i = 0; i < 3; i++) {
            var body = client().post().uri(uri("/ok")).body("{}").retrieve().body(String.class);
            assertThat(body).isEqualTo("fine");
        }
    }
}
