package com.engineeringwithspringboot.showcase.instagram.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Socket;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Programs read the {@code code} (contracts/README.md, "Error codes"). So whoever refuses here, Tomcat's parser, a filter, a
 * route or Spring, says it.
 */
class EveryRefusalHasACodeTest extends EdgeTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "GET /api/drafts HTTP/1.1",                                                        // no Host
            "GET /api/drafts HTTP/1.1|Host: a|Host: b",
            "GET /api/drafts HTTP/1.1|Host: a b",
            "GET /api/<drafts> HTTP/1.1|Host: a",
            "GET /api/drafts/a%2Fb HTTP/1.1|Host: a",
            "GET /api/%zz HTTP/1.1|Host: a",
            "GET /api/drafts HTTP/1.1|Host: a|X-Long: {long}",
            "GET /api/drafts?cursor=%zz HTTP/1.1|Host: a|X-Acting-As: ana",
            "GET /api/drafts HTTP/1.1|Host: a",
            "GET /api/nothing HTTP/1.1|Host: a",
            "GET /api/drafts HTTP/1.1|Host: a|Accept: zz",                                    // an Accept that can't be read
            "GET /api/nothing HTTP/1.1|Host: a|Accept: zz",
            "GET /api/drafts HTTP/1.1|Host: a|Accept: image/png",                             // and one that we haven't got
            "POST /api/meta HTTP/1.1|Host: a|Accept: zz|Content-Length: 0",
            "GET /assets/nothing.js HTTP/1.1|Host: a",
            "GET /api//drafts HTTP/1.1|Host: a",
            "TRACE /api/drafts HTTP/1.1|Host: a|X-Acting-As: ana",
            "FOO /api/meta HTTP/1.1|Host: a",
            "POST /api/meta HTTP/1.1|Host: a|Content-Length: 0",
            "POST /drafts HTTP/1.1|Host: a|Content-Length: 0",
            "POST /api/drafts HTTP/1.1|Host: a|X-Acting-As: ana|Content-Length: 5|Content-Length: 6",
            "POST /api/drafts HTTP/1.1|Host: a|X-Acting-As: ana|Content-Length: many",
            "POST /api/drafts HTTP/1.1|Host: a|X-Acting-As: ana|Content-Length: 70000",
            "POST /api/drafts HTTP/1.1|Host: a|X-Acting-As: ana|Transfer-Encoding: chunked"})
    void whoeverRefuses(String request) throws IOException {
        var answer = ask(request.replace("{long}", "x".repeat(9_000)).replace("|", "\r\n"));

        assertThat(answer).startsWith("HTTP/1.1 4").containsIgnoringCase("Content-Type: application/problem+json")
                .containsPattern("\"code\":\"[a-z-]+\"");
        assertThat(SERVICES.received).isEmpty();
    }

    /** There is one form of every answer, so a good request gets it, whatever it says it accepts. */
    @ParameterizedTest
    @ValueSource(strings = {"zz", "image/png", "text/html", "*/*"})
    void whatIsAcceptedDecidesNothing(String accept) throws IOException {
        for (var path : new String[] {"/api/meta", "/api/system/health", "/api/docs/gateway", "/", "/assets/test.js", "/swagger-ui/index.html"}) {
            assertThat(ask("GET " + path + " HTTP/1.1\r\nHost: a\r\nAccept: " + accept)).as(path).startsWith("HTTP/1.1 200");
        }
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
