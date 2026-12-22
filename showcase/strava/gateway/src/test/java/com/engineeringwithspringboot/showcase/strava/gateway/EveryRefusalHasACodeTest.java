package com.engineeringwithspringboot.showcase.strava.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Socket;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A phone gives a ride up only for a 4xx with a {@code code}; one without it counts as somebody else's on the way
 * (contracts/recording.md, "Answers"). So whoever refuses here, Tomcat's parser, a filter, a route or Spring, says the code.
 */
class EveryRefusalHasACodeTest extends EdgeTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "GET /api/feed HTTP/1.1",                                                        // no Host
            "GET /api/feed HTTP/1.1|Host: a|Host: b",
            "GET /api/feed HTTP/1.1|Host: a b",
            "GET /api/<feed> HTTP/1.1|Host: a",
            "GET /api/athletes/a%2Fb HTTP/1.1|Host: a",
            "GET /api/%zz HTTP/1.1|Host: a",
            "GET /api/feed HTTP/1.1|Host: a|X-Long: {long}",
            "GET /api/feed?cursor=%zz HTTP/1.1|Host: a|X-Acting-As: ada",
            "GET /api/feed HTTP/1.1|Host: a",
            "GET /api/nothing HTTP/1.1|Host: a",
            "GET /assets/nothing.js HTTP/1.1|Host: a",
            "GET /api//feed HTTP/1.1|Host: a",
            "TRACE /api/feed HTTP/1.1|Host: a|X-Acting-As: ada",
            "FOO /api/meta HTTP/1.1|Host: a",
            "POST /api/meta HTTP/1.1|Host: a|Content-Length: 0",
            "POST /follow/ada HTTP/1.1|Host: a|Content-Length: 0",
            "PUT /api/athletes/ada HTTP/1.1|Host: a|X-Acting-As: ada|Content-Length: 5|Content-Length: 6",
            "PUT /api/athletes/ada HTTP/1.1|Host: a|X-Acting-As: ada|Content-Length: many",
            "PUT /api/athletes/ada HTTP/1.1|Host: a|X-Acting-As: ada|Content-Length: 70000",
            "PUT /api/athletes/ada HTTP/1.1|Host: a|X-Acting-As: ada|Transfer-Encoding: chunked"})
    void whoeverRefuses(String request) throws IOException {
        var answer = ask(request.replace("{long}", "x".repeat(9_000)).replace("|", "\r\n"));

        assertThat(answer).startsWith("HTTP/1.1 4").containsIgnoringCase("Content-Type: application/problem+json")
                .containsPattern("\"code\":\"[a-z-]+\"");
        assertThat(SERVICES.received).isEmpty();
    }

    private String ask(String head) throws IOException {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write((head + "\r\nConnection: close\r\n\r\n").getBytes(UTF_8));
            socket.shutdownOutput();
            return new String(socket.getInputStream().readAllBytes(), UTF_8);
        }
    }
}
