package com.engineeringwithspringboot.showcase.strava.e2e;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The main flow may wait for a board that is being put together, and for nothing else that goes wrong. */
class BoardsTest {

    private final AtomicInteger asked = new AtomicInteger();
    private HttpServer server;
    private volatile int status;
    private volatile String body;

    /** Answers {@code status} and {@code body} to the second question, and a board to every other. */
    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            var second = asked.incrementAndGet() == 2;
            var answer = (second ? body : "{\"me\":{\"metres\":7}}").getBytes(UTF_8);
            exchange.sendResponseHeaders(second ? status : 200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void aBoardThatIsBeingRebuiltIsWaitedFor() {
        status = 503;
        body = "{\"code\":\"being-rebuilt\"}";
        boards().await15SecondsFor(7, 7);
        assertThat(asked).hasValueGreaterThan(4);
    }

    @Test
    void anyOtherFailureCounts() {
        for (var failure : new String[] {"500 unexpected", "503 leaderboards-unavailable", "503 database-unavailable", "502 upstream-unavailable"}) {
            asked.set(0);
            status = Integer.parseInt(failure.substring(0, 3));
            body = "{\"code\":\"" + failure.substring(4) + "\"}";
            assertThatThrownBy(() -> boards().await15SecondsFor(7, 7)).as(failure).isInstanceOf(AssertionError.class).hasMessageContaining(failure.substring(4));
        }
    }

    private Boards boards() {
        return new Boards(new Caller("http://127.0.0.1:" + server.getAddress().getPort(), "ada"));
    }
}
