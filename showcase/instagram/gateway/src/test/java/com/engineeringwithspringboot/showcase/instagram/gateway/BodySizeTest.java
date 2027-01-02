package com.engineeringwithspringboot.showcase.instagram.gateway;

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

/** 16 KB, by the length the request states; and what becomes of half a body. */
class BodySizeTest extends EdgeTest {

    @ParameterizedTest
    @CsvSource({"POST, /api/drafts", "POST, " + ADDRESSES, "PUT, " + DRAFT + "/parts/3", "PUT, /api/people/ben/follow"})
    void theLimit(String method, String path) {
        var most = new byte[16 * 1024];
        ThreadLocalRandom.current().nextBytes(most);

        assertThat(send(request(method, path, ANA).method(method, BodyPublishers.ofByteArray(most))).statusCode()).isEqualTo(200);
        assertThat(SERVICES.onlyOne().body()).isEqualTo(most);
        assertThat(SERVICES.onlyOne().headers().getContentLength()).isEqualTo(most.length);

        SERVICES.reset();
        for (int size : new int[] {most.length + 1, 2_000_000}) {
            var tooMuch = BodyPublishers.ofByteArray(Arrays.copyOf(most, size));
            assertRefused(send(request(method, path, ANA).method(method, tooMuch)), 413, "body-too-large");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aBodyThatDoesNotSayItsLengthIsRefused() throws IOException {
        var small = request("POST", "/api/drafts", ANA).POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[10])));
        assertRefused(send(small), 400, "invalid-request");
        assertThat(raw("POST /api/drafts", "X-Acting-As: ana", "Transfer-Encoding: chunked", "Content-Length: 5"))
                .startsWith("HTTP/1.1 400").contains("\"code\":\"invalid-request\"");
        assertThat(raw("POST /api/drafts", "X-Acting-As: ana", "Content-Length: 5", "Content-Length: 6")).startsWith("HTTP/1.1 400");
        assertThat(raw("POST /api/drafts", "X-Acting-As: ana", "Content-Length: -1")).startsWith("HTTP/1.1 400");
        assertThat(SERVICES.received).isEmpty();
    }

    /** Finishing, following, unfollowing and discarding have none. */
    @Test
    void noBodyAtAllNeedsNoLength() throws IOException {
        for (var request : new String[] {"POST " + DRAFT + "/finish", "PUT /api/people/ben/follow", "DELETE /api/people/ben/follow",
                "DELETE " + DRAFT}) {
            SERVICES.reset();
            assertThat(raw(request, "X-Acting-As: ana")).startsWith("HTTP/1.1 200");
            assertThat(SERVICES.onlyOne().body()).isEmpty();
        }
    }

    /** Neither the form nor the parts are taken apart on the way: the service gets the bytes, and says no to the type. */
    @ParameterizedTest
    @ValueSource(strings = {"application/x-www-form-urlencoded", "multipart/form-data; boundary=b"})
    void aFormStaysABody(String type) {
        var form = "--b\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n1\r\n--b--\r\n";
        var request = request("POST", ADDRESSES, ANA).setHeader("Content-Type", type).POST(BodyPublishers.ofString(form));

        assertThat(send(request).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target()).isEqualTo(ADDRESSES);
        assertThat(SERVICES.onlyOne().body()).asString().isEqualTo(form);
    }

    /**
     * A phone with a bad signal sends half of what it has to say and then nothing. It must not read that as said, nor as refused:
     * 408 is for trying again.
     */
    @Test
    void aBodyThatStopsHalfwayIsNeitherSaidNorRefused() throws IOException {
        assertThat(half(false)).startsWith("HTTP/1.1 408").contains("\"status\":408");
        assertThat(SERVICES.received).as("no service took it for a whole one").isEmpty();
        assertThat(get("/api/feed/newest", ANA).statusCode()).isEqualTo(200);
    }

    @Test
    void aBodyWhoseSenderHasGoneIsNotTakenForAWholeOne() throws IOException {
        assertThat(half(true)).doesNotStartWith("HTTP/1.1 2");
        assertThat(SERVICES.received).isEmpty();
    }

    private String half(boolean gone) throws IOException {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(20_000);
            socket.getOutputStream().write(("POST /api/drafts HTTP/1.1\r\nHost: localhost\r\n"
                    + "X-Acting-As: ana\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: 16000\r\n\r\n"
                    + "x".repeat(12_000)).getBytes(UTF_8));
            if (gone) {
                socket.shutdownOutput();
            }
            return new String(socket.getInputStream().readAllBytes(), UTF_8);
        }
    }
}
