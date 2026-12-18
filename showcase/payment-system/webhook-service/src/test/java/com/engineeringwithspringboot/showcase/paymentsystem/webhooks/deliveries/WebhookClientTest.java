package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.WebhooksProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.egress.EgressPolicy;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Shops that answer badly, byte by byte on a plain socket. The deadline of an attempt is 1 s here. */
class WebhookClientTest {

    private static final WebhooksProperties PROPERTIES = new WebhooksProperties("topic", null, List.of("127.0.0.1"), 10,
            Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(1), 3, Duration.ofSeconds(1),
            Duration.ofSeconds(1), Duration.ofSeconds(5), Duration.ofSeconds(1), 4, 3, Duration.ofDays(30));

    interface Answer {
        void to(OutputStream out) throws IOException, InterruptedException;
    }

    private WebhookClient client;
    private ServerSocket server;

    @BeforeEach
    void listen() throws IOException {
        server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
        client = new WebhookClient(SystemDefaultDnsResolver.INSTANCE,
                new EgressPolicy(List.of("127.0.0.1:" + server.getLocalPort())), PROPERTIES);
    }

    @AfterEach
    void close() throws IOException {
        server.close();
        client.close();
    }

    private Outcome postTo(Answer answer) {
        Thread.ofVirtual().start(() -> {
            try (var socket = server.accept()) {
                socket.getInputStream().read(new byte[8192]);
                answer.to(socket.getOutputStream());
            } catch (IOException | InterruptedException e) {
                // the client hung up
            }
        });
        return client.post("http://127.0.0.1:" + server.getLocalPort() + "/", "evt_1", "{}".getBytes(UTF_8), "whsec_1");
    }

    /** One byte every 100 ms: no single wait is long, and the whole would take minutes. */
    private static void trickle(OutputStream out) throws IOException, InterruptedException {
        for (int i = 0; i < 60; i++) {
            out.write('x');
            out.flush();
            Thread.sleep(100);
        }
    }

    @Test
    void aBodySentAByteAtATimeIsCutOffAtTheDeadline() {
        var outcome = postTo(out -> {
            out.write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\n".getBytes(UTF_8));
            trickle(out);
        });
        assertThat(outcome.durationMs()).isBetween(900L, 2500L);
        assertThat(outcome.error()).isEqualTo("no complete answer within 1 s");
        assertThat(outcome.delivered()).isFalse();
    }

    @Test
    void headersSentAByteAtATimeAreCutOffAtTheDeadline() {
        var outcome = postTo(out -> {
            out.write("HTTP/1.1 200 OK\r\nX-Slow: ".getBytes(UTF_8));
            trickle(out);
        });
        assertThat(outcome.durationMs()).isBetween(900L, 2500L);
        assertThat(outcome.error()).isEqualTo("no complete answer within 1 s");
    }

    @Test
    void whatAShopSendsNeverGetsIntoTheError() {
        var outcome = postTo(out -> out.write("not http \0 at all\r\n\r\n".getBytes(UTF_8)));
        assertThat(outcome.delivered()).isFalse();
        assertThat(outcome.error()).isEqualTo("the connection broke, or the answer wasn't HTTP");
    }

    @Test
    void anEndlessBodyIsNotReadToItsEnd() {
        var outcome = postTo(out -> {
            out.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".getBytes(UTF_8));
            for (var block = new byte[64 * 1024]; ; ) {
                out.write(block);
            }
        });
        assertThat(outcome.statusCode()).isEqualTo(200);
        assertThat(outcome.durationMs()).isLessThan(900);
    }

    @Test
    void noOneListeningIsAFailedAttempt() throws IOException {
        server.close();
        var outcome = client.post("http://127.0.0.1:" + server.getLocalPort() + "/", "evt_1", "{}".getBytes(UTF_8), "whsec_1");
        assertThat(outcome.error()).isEqualTo("connection refused");
    }
}
