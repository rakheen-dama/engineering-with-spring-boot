package com.engineeringwithspringboot.newsaggregator.ingestion.egress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Consumer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * {@link Egress#within}: a response that never completes is abandoned at the deadline, even when every single read
 * returns inside the read timeout (a drip) or the body's end is held back (a delayed EOF).
 */
class EgressDeadlineTest {

    private static final Duration READ_TIMEOUT = Duration.ofSeconds(1);
    private static final Duration DEADLINE = Duration.ofMillis(1500);

    @Test
    void aCompleteResponseIsRead() throws IOException {
        try (var server = server(out -> write(out, "hello"))) {
            assertThat(Egress.within(DEADLINE, () -> get(server))).isEqualTo("hello");
        }
    }

    @Test
    @Tag("timing")      // a wall-clock bound: timingTest runs it, on an idle machine
    void aDripIsAbandonedAtTheDeadline() throws IOException {
        try (var server = server(out -> {
            while (true) {
                write(out, "x");
                pause(200);
            }
        })) {
            assertAbandoned(server);
        }
    }

    @Test
    @Tag("timing")      // a wall-clock bound: timingTest runs it, on an idle machine
    void aHeldBackEndIsAbandonedAtTheDeadline() throws IOException {
        // Bytes at 0, 0.5 and 1.0 s (every gap well inside the 1 s read timeout), then nothing: the read that follows
        // would give up by its own timeout only at 2.0 s, so returning by 1.8 s means the deadline (1.5 s)
        // interrupted a read that was blocked.
        try (var server = server(out -> {
            write(out, "almost");
            pause(500);
            write(out, " done");
            pause(500);
            write(out, "!");
            pause(10_000);
        })) {
            assertAbandoned(server);
        }
    }

    private static void assertAbandoned(ServerSocket server) {
        long start = System.nanoTime();
        assertThatThrownBy(() -> Egress.within(DEADLINE, () -> get(server)))
                .isInstanceOf(Egress.DeadlineExceeded.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).as("time until the caller got its thread back")
                .isLessThan(DEADLINE.plusMillis(300));
    }

    /** A server that answers one request: headers without a length (the body ends when the connection closes). */
    private static ServerSocket server(Consumer<OutputStream> body) throws IOException {
        var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));    // where get() connects
        Thread.ofVirtual().start(() -> {
            try (var socket = server.accept()) {
                socket.getInputStream().read(new byte[4096]);
                var out = socket.getOutputStream();
                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nConnection: close\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
                body.accept(out);
            } catch (IOException | UncheckedIOException e) {
                // the client hung up
            }
        });
        return server;
    }

    private static String get(ServerSocket server) throws IOException {
        var connection = Egress.noRedirects(READ_TIMEOUT);
        var request = connection.createRequest(URI.create("http://127.0.0.1:" + server.getLocalPort() + "/"),
                HttpMethod.GET);
        try (var response = request.execute()) {
            return new String(Egress.read(response.getBody(), 1_000_000), StandardCharsets.UTF_8);
        }
    }

    private static void write(OutputStream out, String text) {
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UncheckedIOException(new IOException(e));
        }
    }
}
