package com.engineeringwithspringboot.showcase.topk.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.Socket;
import java.net.http.HttpRequest.BodyPublishers;
import java.util.Arrays;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 64 KB, by the length the request states; and what becomes of half a body. */
class BodySizeTest extends EdgeTest {

    private static final String NAMED = "\"errors\":[{\"field\":\"Content-Length\",\"message\":";

    @ParameterizedTest
    @CsvSource({"POST, " + LOANS, "PUT, " + LENDING, "POST, /api/demo/lost-answers"})
    void theLimit(String method, String path) {
        var most = new byte[64 * 1024];
        ThreadLocalRandom.current().nextBytes(most);

        assertThat(send(request(method, path).method(method, BodyPublishers.ofByteArray(most))).statusCode()).isEqualTo(200);
        assertThat(SERVICES.onlyOne().body()).isEqualTo(most);
        assertThat(SERVICES.onlyOne().headers().getContentLength()).isEqualTo(most.length);

        SERVICES.reset();
        for (int size : new int[] {most.length + 1, 2_000_000}) {
            var tooMuch = BodyPublishers.ofByteArray(Arrays.copyOf(most, size));
            assertRefused(send(request(method, path).method(method, tooMuch)), 413, "body-too-large");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aBodyThatDoesNotSayItsLengthIsRefused() throws IOException {
        var small = request("POST", LOANS).POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[10])));
        var refused = send(small);
        assertRefused(refused, 400, "invalid-request");
        assertThat(refused.body()).contains(NAMED);
        assertThat(raw("POST " + LOANS)).as("nor is there a body").startsWith("HTTP/1.1 400").contains("\"code\":\"invalid-request\"", NAMED);
        assertThat(raw("PUT " + LENDING, "Transfer-Encoding: chunked")).startsWith("HTTP/1.1 400").contains(NAMED);
        assertThat(raw("POST " + LOANS, "Transfer-Encoding: chunked", "Content-Length: 5"))
                .startsWith("HTTP/1.1 400").contains("\"code\":\"invalid-request\"");
        assertThat(raw("POST " + LOANS, "Content-Length: 5", "Content-Length: 6")).startsWith("HTTP/1.1 400");
        assertThat(raw("POST " + LOANS, "Content-Length: -1")).startsWith("HTTP/1.1 400");
        assertThat(SERVICES.received).isEmpty();
    }

    /** Comparing the books has none. */
    @Test
    void noBodyAtAllNeedsNoLength() throws IOException {
        assertThat(raw("POST /api/demo/comparison")).startsWith("HTTP/1.1 200");
        assertThat(SERVICES.onlyOne().body()).isEmpty();
    }

    /** Neither the form nor the parts are taken apart on the way: the service gets the bytes, and says no to the type. */
    @ParameterizedTest
    @ValueSource(strings = {"application/x-www-form-urlencoded", "multipart/form-data; boundary=b"})
    void aFormStaysABody(String type) {
        var form = "--b\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n1\r\n--b--\r\n";
        var request = request("POST", LOANS).setHeader("Content-Type", type).POST(BodyPublishers.ofString(form));

        assertThat(send(request).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target()).isEqualTo(LOANS);
        assertThat(SERVICES.onlyOne().body()).asString().isEqualTo(form);
    }

    /** A desk sends half of its loans and then nothing. It must not read that as recorded, nor as refused: it would stop trying. */
    @Test
    void aBodyThatStopsHalfwayIsNeitherSaidNorRefused() throws IOException {
        assertThat(half("POST " + LOANS, false)).startsWith("HTTP/1.1 408").contains("\"status\":408", "\"code\":\"not-recorded\"",
                "\"detail\":\"The loans may not have been recorded. Hand them in again with the same key.\"");
        assertThat(half("PUT " + LENDING, false)).startsWith("HTTP/1.1 408").contains("\"status\":408", "\"code\":\"invalid-request\"");
        assertThat(SERVICES.received).as("no service took it for a whole one").isEmpty();
        assertThat(get(BOARD).statusCode()).isEqualTo(200);
    }

    @Test
    void aBodyWhoseSenderHasGoneIsNotTakenForAWholeOne() throws IOException {
        assertThat(half("POST " + LOANS, true)).doesNotStartWith("HTTP/1.1 2");
        assertThat(SERVICES.received).isEmpty();
    }

    private String half(String request, boolean gone) throws IOException {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(20_000);
            socket.getOutputStream().write((request + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: 16000\r\n\r\n"
                    + "x".repeat(12_000)).getBytes(UTF_8));
            if (gone) {
                socket.shutdownOutput();
            }
            return new String(socket.getInputStream().readAllBytes(), UTF_8);
        }
    }
}
