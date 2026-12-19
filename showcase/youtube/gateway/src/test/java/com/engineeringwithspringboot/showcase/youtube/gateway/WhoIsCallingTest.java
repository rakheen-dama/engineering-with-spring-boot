package com.engineeringwithspringboot.showcase.youtube.gateway;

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

    private static final String[] FORGED = {"X-User-Id: " + INES, "x-user-id: wil", "X-Caller-Token: forged",
            "x-caller-token: token-video-service", "Cookie: a=b", "Authorization: Bearer x",
            "Connection: X-User-Id, X-Caller-Token"};

    @ParameterizedTest
    @MethodSource("com.engineeringwithspringboot.showcase.youtube.gateway.RoutesTest#operations")
    void aForgedIdentityIsDroppedOnEveryRoute(RoutesTest.Operation operation) throws IOException {
        var headers = new ArrayList<>(List.of(FORGED));
        headers.add("X-Acting-As: " + MARA);
        headers.add("Content-Length: 0");
        assertThat(raw(operation.method() + " " + operation.path(), headers.toArray(String[]::new))).startsWith("HTTP/1.1 200");

        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.headers().get("X-User-Id")).isEqualTo(operation.needsSomebody() ? List.of(MARA) : null);
        assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly("token-" + operation.service());
        for (var dropped : List.of("X-Acting-As", "Cookie", "Authorization")) {
            assertThat(forwarded.headers().get(dropped)).as(dropped).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/shelf", "/api/uploads", "/api/clips/" + CLIP + "/steps"})
    void aForgedIdentityAloneIsNobody(String path) throws IOException {
        assertThat(raw("GET " + path, FORGED)).startsWith("HTTP/1.1 401").contains("\"code\":\"not-signed-in\"");
        assertThat(SERVICES.received).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "m", "Mara", "MARA", "mara1", "mara,ines", "mara ines", "ma-ra", "../mara", "mára",
            "abcdefghijklmnopqrstu"})
    void whatIsNotAPersonsIdIsNobody(String who) throws IOException {
        var answer = raw("GET /api/shelf", "X-Acting-As: " + who);

        assertThat(answer).startsWith("HTTP/1.1 401").contains("\"code\":\"not-signed-in\"");
        if (!who.isEmpty() && who.length() > 1) {
            assertThat(answer).as("never repeats what was sent").doesNotContain(who);
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void twoAtOnceAreNobody() throws IOException {
        for (var second : List.of(INES, MARA, "")) {
            assertThat(raw("GET /api/shelf", "X-Acting-As: " + MARA, "x-acting-as: " + second)).startsWith("HTTP/1.1 401")
                    .contains("\"code\":\"not-signed-in\"");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** Two people at the same moment over the same connections: nobody becomes the other. */
    @Test
    void twoAtTheSameTimeStayThemselves() throws Exception {
        SERVICES.answer(Services.VIDEO, exchange -> Services.json(exchange, 200,
                "{\"for\":\"" + exchange.getRequestHeaders().getFirst("X-User-Id") + "\"}"));
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var go = new CountDownLatch(1);
            var answers = IntStream.range(0, 60).mapToObj(i -> threads.submit(() -> {
                var who = i % 2 == 0 ? MARA : INES;
                go.await(10, TimeUnit.SECONDS);
                return List.of(who, get("/api/positions", who).body());
            })).toList();
            go.countDown();
            for (var answer : answers) {
                var pair = answer.get(20, TimeUnit.SECONDS);
                assertThat(pair.getLast()).isEqualTo("{\"for\":\"" + pair.getFirst() + "\"}");
            }
        }
    }
}
