package com.engineeringwithspringboot.showcase.strava.gateway;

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

/** 512 KB for points, 64 KB for anything else, by the length the request states; and what becomes of half a body. */
class BodySizeTest extends EdgeTest {

    @ParameterizedTest
    @CsvSource({"PUT, " + POINTS + ", 512", "POST, " + POINTS + ", 64", "PUT, " + ACTIVITY + ", 64", "POST, " + LIVE + ", 64",
            "PUT, /api/friends/ben, 64", "PATCH, " + ACTIVITY + ", 64"})
    void theLimit(String method, String path, int kilobytes) {
        var most = new byte[kilobytes * 1024];
        ThreadLocalRandom.current().nextBytes(most);

        assertThat(send(request(method, path, ADA).method(method, BodyPublishers.ofByteArray(most))).statusCode()).isEqualTo(200);
        assertThat(SERVICES.onlyOne().body()).isEqualTo(most);
        assertThat(SERVICES.onlyOne().headers().getContentLength()).isEqualTo(most.length);

        SERVICES.reset();
        for (int size : new int[] {most.length + 1, 2_000_000}) {
            var tooMuch = BodyPublishers.ofByteArray(Arrays.copyOf(most, size));
            assertRefused(send(request(method, path, ADA).method(method, tooMuch)), 413, "body-too-large");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** An address that looks like the one for points and isn't gets the small limit. */
    @ParameterizedTest
    @ValueSource(strings = {"/api/athletes/ada?x=/api/athletes/ada/activities/x/points/0", "/api/friends/points",
            "/api/athletes/ada/activities/points"})
    void onlyPointsMayBeLarge(String path) {
        var request = request("PUT", path, ADA).PUT(BodyPublishers.ofByteArray(new byte[100_000]));
        assertRefused(send(request), 413, "body-too-large");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aBodyThatDoesNotSayItsLengthIsRefused() throws IOException {
        for (var path : new String[] {POINTS, ACTIVITY}) {
            var small = request("PUT", path, ADA).PUT(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[10])));
            assertRefused(send(small), 411, "length-required");
        }
        assertThat(raw("PUT " + POINTS, "X-Acting-As: ada", "Transfer-Encoding: chunked", "Content-Length: 5"))
                .startsWith("HTTP/1.1 411").contains("\"code\":\"length-required\"");
        assertThat(raw("PUT " + POINTS, "X-Acting-As: ada", "Content-Length: 5", "Content-Length: 6")).startsWith("HTTP/1.1 400");
        assertThat(raw("PUT " + POINTS, "X-Acting-As: ada", "Content-Length: -1")).startsWith("HTTP/1.1 400");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void noBodyAtAllNeedsNoLength() throws IOException {
        for (var method : new String[] {"PUT", "DELETE"}) {
            SERVICES.reset();
            assertThat(raw(method + " /api/friends/ben", "X-Acting-As: ada")).startsWith("HTTP/1.1 200");
            assertThat(SERVICES.onlyOne().body()).isEmpty();
        }
    }

    /** Neither the form nor the parts are taken apart on the way: the service gets the bytes, and says no to the type. */
    @ParameterizedTest
    @ValueSource(strings = {"application/x-www-form-urlencoded", "multipart/form-data; boundary=b"})
    void aFormStaysABody(String type) {
        var form = "--b\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n1\r\n--b--\r\n";
        var request = request("POST", LIVE, ADA).setHeader("Content-Type", type).POST(BodyPublishers.ofString(form));

        assertThat(send(request).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target()).isEqualTo(LIVE);
        assertThat(SERVICES.onlyOne().body()).asString().isEqualTo(form);
    }

    /**
     * A phone with a bad signal sends half of "that was all of it" and then nothing. It must not read that as saved (it
     * would forget its copy), nor as refused (it would stop trying): 408 is "again" (contracts/vectors/saving.json).
     */
    @Test
    void aBodyThatStopsHalfwayIsNeitherSavedNorRefused() throws IOException {
        for (var path : new String[] {ACTIVITY, POINTS}) {
            assertThat(half(path, false)).startsWith("HTTP/1.1 408").contains("\"status\":408");
        }
        assertThat(SERVICES.received).as("no service took it for a whole one").isEmpty();
        assertThat(get("/api/feed", ADA).statusCode()).isEqualTo(200);
    }

    @Test
    void aBodyWhoseSenderHasGoneIsNotTakenForAWholeOne() throws IOException {
        assertThat(half(ACTIVITY, true)).doesNotStartWith("HTTP/1.1 2");
        assertThat(SERVICES.received).isEmpty();
    }

    private String half(String path, boolean gone) throws IOException {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(20_000);
            socket.getOutputStream().write(("PUT " + path + " HTTP/1.1\r\nHost: localhost\r\nX-Acting-As: ada\r\nConnection: close\r\n"
                    + "Content-Type: application/json\r\nContent-Length: 60000\r\n\r\n" + "x".repeat(40_000)).getBytes(UTF_8));
            if (gone) {
                socket.shutdownOutput();
            }
            return new String(socket.getInputStream().readAllBytes(), UTF_8);
        }
    }
}
