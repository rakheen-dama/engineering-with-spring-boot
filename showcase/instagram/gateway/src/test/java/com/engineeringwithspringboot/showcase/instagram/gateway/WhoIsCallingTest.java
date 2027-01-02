package com.engineeringwithspringboot.showcase.instagram.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** contracts/README.md, "Who is calling": what a client says about itself counts for nothing but X-Acting-As. */
class WhoIsCallingTest extends EdgeTest {

    private static final String[] FORGED = {"X-User-Id: " + BEN, "x-user-id: dan", "X-Caller-Token: forged",
            "x-caller-token: token-of-post-service", "Cookie: a=b", "Authorization: Bearer x",
            "Connection: X-User-Id, X-Caller-Token"};

    @ParameterizedTest
    @MethodSource("com.engineeringwithspringboot.showcase.instagram.gateway.RoutesTest#operations")
    void aForgedIdentityIsDroppedOnEveryRoute(RoutesTest.Operation operation) throws IOException {
        var headers = new ArrayList<>(List.of(FORGED));
        headers.add("X-Acting-As: " + ANA);
        headers.add("Content-Length: 0");
        assertThat(raw(operation.method() + " " + operation.path(), headers.toArray(String[]::new))).startsWith("HTTP/1.1 200");

        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.headers().get("X-User-Id")).containsExactly(ANA);
        assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly(token(operation.service()));
        for (var dropped : List.of("X-Acting-As", "Cookie", "Authorization")) {
            assertThat(forwarded.headers().get(dropped)).as(dropped).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/drafts", DRAFT, "/api/feed", "/api/feed/newest", "/api/people", DRAFT + "/steps"})
    void aForgedIdentityAloneIsNobody(String path) throws IOException {
        assertThat(raw("GET " + path, FORGED)).startsWith("HTTP/1.1 401").contains("\"code\":\"not-signed-in\"");
        assertThat(SERVICES.received).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "Ana", "ANA", "1ana", "-ana", "ana,ben", "ana ben", "ana_b", "../ana", "an\u00e1", "ana%",
            "a23456789012345678901234567890123"})
    void whatIsNotAPersonsIdIsNobody(String who) throws IOException {
        var answer = raw("GET /api/drafts", "X-Acting-As: " + who);

        assertThat(answer).startsWith("HTTP/1.1 401").contains("\"code\":\"not-signed-in\"");
        if (!who.isEmpty() && who.length() > 1) {
            assertThat(answer).as("never repeats what was sent").doesNotContain(who);
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ana", "ben", "cleo", "dan", "the-gallery"})
    void theFivePass(String who) {
        assertThat(get("/api/drafts", who).statusCode()).isEqualTo(200);
        assertThat(SERVICES.onlyOne().headers().get("X-User-Id")).containsExactly(who);
    }

    /** With an account or without: one can't act as anybody else. */
    @ParameterizedTest
    @ValueSource(strings = {"an", "ana-2", "fan-01", "fan-60", "the-galler", "a2345678901234567890123456789012"})
    void nobodyElseDoes(String who) {
        assertRefused(get("/api/drafts", who), 401, "person-unknown");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void twoAtOnceAreNobody() throws IOException {
        for (var second : List.of(BEN, ANA, "")) {
            assertThat(raw("GET /api/drafts", "X-Acting-As: " + ANA, "x-acting-as: " + second)).startsWith("HTTP/1.1 401")
                    .contains("\"code\":\"not-signed-in\"");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** Two people at the same moment over the same connections: nobody becomes the other. Fewer at once than a service may hold. */
    @Test
    void twoAtTheSameTimeStayThemselves() throws Exception {
        SERVICES.answer(Services.POST, exchange -> Services.json(exchange, 200,
                "{\"for\":\"" + exchange.getRequestHeaders().getFirst("X-User-Id") + "\"}"));
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var go = new CountDownLatch(1);
            var answers = IntStream.range(0, 40).mapToObj(i -> threads.submit(() -> {
                var who = i % 2 == 0 ? ANA : BEN;
                go.await(10, TimeUnit.SECONDS);
                return List.of(who, get("/api/drafts", who).body());
            })).toList();
            go.countDown();
            for (var answer : answers) {
                var pair = answer.get(20, TimeUnit.SECONDS);
                assertThat(pair.getLast()).isEqualTo("{\"for\":\"" + pair.getFirst() + "\"}");
            }
        }
    }
}
