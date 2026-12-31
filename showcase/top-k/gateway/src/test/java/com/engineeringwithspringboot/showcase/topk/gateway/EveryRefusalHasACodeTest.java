package com.engineeringwithspringboot.showcase.topk.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Socket;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Desks and the page act on the {@code code}: whoever refuses here, Tomcat's parser, a filter, a route or Spring, says one. */
class EveryRefusalHasACodeTest extends EdgeTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "GET /v1/sheets HTTP/1.1",                                                        // no Host
            "GET /v1/sheets HTTP/1.1|Host: a|Host: b",
            "GET /v1/sheets HTTP/1.1|Host: a b",
            "GET /v1/<sheets> HTTP/1.1|Host: a",
            "GET /v1/titles/a%2Fb HTTP/1.1|Host: a",
            "GET /api/%zz HTTP/1.1|Host: a",
            "GET /v1/sheets HTTP/1.1|Host: a|X-Long: {long}",
            "GET /v1/board/today?limit=%zz HTTP/1.1|Host: a",
            "GET /v1/loans HTTP/1.1|Host: a",
            "GET /api/nothing HTTP/1.1|Host: a",
            "GET /assets/nothing.js HTTP/1.1|Host: a",
            "GET /v1//sheets HTTP/1.1|Host: a",
            "TRACE /v1/sheets HTTP/1.1|Host: a",
            "FOO /api/meta HTTP/1.1|Host: a",
            "POST /api/meta HTTP/1.1|Host: a|Content-Length: 0",
            "POST /sheets HTTP/1.1|Host: a|Content-Length: 0",
            "POST /v1/loans HTTP/1.1|Host: a|Content-Length: 5|Content-Length: 6",
            "POST /v1/loans HTTP/1.1|Host: a|Content-Length: many",
            "POST /v1/loans HTTP/1.1|Host: a|Content-Length: 70000",
            "POST /v1/loans HTTP/1.1|Host: a|Transfer-Encoding: chunked"})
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
