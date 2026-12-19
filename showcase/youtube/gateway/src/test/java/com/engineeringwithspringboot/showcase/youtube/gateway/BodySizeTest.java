package com.engineeringwithspringboot.showcase.youtube.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 64 KB, whether the request says its length or not. One that is too large never starts to reach a service. */
class BodySizeTest extends EdgeTest {

    private static final int LIMIT = 64 * 1024;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theLimit(boolean chunked) {
        for (var size : new int[] {LIMIT + 1, 5 * LIMIT}) {
            assertRefused(send(request("POST", "/api/uploads", MARA).POST(body(size, chunked))), 413, "body-too-large");
        }
        assertThat(SERVICES.received).isEmpty();

        assertThat(send(request("POST", "/api/uploads", MARA).POST(body(LIMIT, chunked))).statusCode()).isEqualTo(200);
        assertThat(SERVICES.onlyOne().body()).hasSize(LIMIT);
    }

    /** The client goes away in the middle of its body: no service gets half a request. */
    @Test
    void halfABodyIsNotForwarded() throws Exception {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("POST /api/uploads HTTP/1.1\r\nHost: localhost\r\nX-Acting-As: " + MARA
                    + "\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n{\"title\":").getBytes(UTF_8));
            socket.shutdownOutput();
            try {
                socket.getInputStream().readAllBytes();
            } catch (IOException e) {
                // closed without an answer: just as well
            }
        }
        assertThat(SERVICES.received).isEmpty();
    }

    private static BodyPublisher body(int size, boolean chunked) {
        var bytes = "x".repeat(size).getBytes(UTF_8);
        return chunked ? BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes))
                : BodyPublishers.ofByteArray(bytes);
    }
}
