package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.http.HttpRequest.BodyPublishers;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** 64 KB, whether the request says its length or not. One that is too large never starts to reach a service. */
class BodySizeTest extends EdgeTest {

    private static final int LIMIT = 64 * 1024;

    @ParameterizedTest
    @CsvSource({"/api/transfers, false", "/api/transfers, true", "/webhooks/payments, false", "/webhooks/payments, true"})
    void theLimit(String path, boolean chunked) {
        for (var size : new int[] {LIMIT + 1, 5 * LIMIT}) {
            assertRefused(send(request("POST", path, ADA).POST(body(size, chunked))), 413, "body-too-large");
        }
        assertThat(SERVICES.received).isEmpty();

        assertThat(send(request("POST", path, ADA).POST(body(LIMIT, chunked))).statusCode()).isEqualTo(200);
        assertThat(SERVICES.onlyOne().body()).hasSize(LIMIT);
    }

    /** The client goes away in the middle of its body: no service gets half a payment. */
    @Test
    void halfABodyIsNotForwarded() throws Exception {
        try (var socket = new java.net.Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("POST /api/transfers HTTP/1.1\r\nHost: localhost\r\nX-Acting-As: " + ADA
                    + "\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n{\"amount\":").getBytes(UTF_8));
            socket.shutdownOutput();
            readToTheEnd(socket);
        }
        assertThat(SERVICES.received).isEmpty();
    }

    private static void readToTheEnd(java.net.Socket socket) {
        try {
            socket.getInputStream().readAllBytes();
        } catch (IOException e) {
            // closed without an answer: just as well
        }
    }

    private static java.net.http.HttpRequest.BodyPublisher body(int size, boolean chunked) {
        var bytes = "x".repeat(size).getBytes(UTF_8);
        return chunked ? BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes))
                : BodyPublishers.ofByteArray(bytes);
    }
}
