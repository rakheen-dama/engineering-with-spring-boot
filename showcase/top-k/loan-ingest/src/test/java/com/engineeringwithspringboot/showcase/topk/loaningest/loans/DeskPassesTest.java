package com.engineeringwithspringboot.showcase.topk.loaningest.loans;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.App;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Contract;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Passes;
import java.net.Socket;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/** contracts/vectors/passes.json, case by case, at the door (gap 13). */
@ExtendWith(OutputCaptureExtension.class)
class DeskPassesTest {

    private static final JsonNode VECTORS = Contract.vectors("passes");

    private final App app = App.shared();

    @TestFactory
    Stream<DynamicTest> cases() {
        assertThat(VECTORS.required("key").asString()).isEqualTo(Passes.KEY);
        return VECTORS.required("cases").valueStream().map(one -> DynamicTest.dynamicTest(one.required("name").asString(), () -> {
            var request = app.request("/v1/loans").header("Content-Type", "application/json").header("Idempotency-Key", UUID.randomUUID().toString())
                    .POST(BodyPublishers.ofString(App.loans(App.titles(1))));
            if (!one.required("header").isNull()) {
                request.header("Authorization", one.required("header").asString());
            }
            var reply = app.send(request);
            assertThat(reply.status()).isEqualTo(one.required("answer").asInt());
            if (reply.status() != 202) {
                assertThat(reply.code()).isEqualTo(one.required("code").asString());
            }
            assertThat(reply.headers().allValues("WWW-Authenticate")).isEqualTo(reply.status() == 401 ? List.of("Bearer") : List.of());
        }));
    }

    @TestFactory
    Stream<DynamicTest> theTestsOwnPassesAreRight() {
        return VECTORS.required("passes").valueStream().map(one -> DynamicTest.dynamicTest(one.required("deskId").asString(), () ->
                assertThat(Passes.of(one.required("deskId").asString())).isEqualTo(one.required("pass").asString())));
    }

    /** More of what isn't exactly a pass. */
    @Test
    void almost() {
        var pass = Passes.of("desk-01");
        for (var header : new String[] {"Bearer  " + pass, "Bearer " + pass + " ", "Bearer " + pass + "." + pass, "Bearer " + pass + ", Bearer " + pass,
                "Bearer .", "Bearer x." + "A".repeat(5_000), "Bearer " + "a".repeat(33) + pass}) {
            var reply = app.send(app.request("/v1/loans").header("Authorization", header).POST(BodyPublishers.noBody()));
            // HTTP cuts the space at the end of a header: then it is exactly a pass, and the next thing is wrong
            assertThat(reply.code()).as(header).isEqualTo(header.endsWith(" ") ? "unsupported-media-type" : "pass-invalid");
        }
    }

    @Test
    void neverInALogOrAnAnswer(CapturedOutput output) {
        var good = Passes.of("desk-01");
        var wrong = good.replace("desk-01", "desk-02");
        for (var pass : new String[] {good, wrong, Passes.of("desk-13")}) {
            for (var body : new String[] {App.loans("a"), "{", "{\"loans\":[]}"}) {
                assertThat(app.post(pass, "k", body).text()).doesNotContain(good.substring(8), pass, Passes.KEY);
            }
        }
        assertThat(output.getAll()).doesNotContain(good.substring(8), Passes.of("desk-13").substring(8), Passes.KEY, App.TOKEN);
    }

    /**
     * Tomcat refuses these, or a part of them, before any of our code runs, and has log lines of its own that quote what was sent:
     * once a day for each of its processors, so every case has a service that hasn't refused anything yet.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "POST /v1/loans HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer %s\u0001\r\n",
            "POST /v1/loans?pass=%s\" HTTP/1.1\r\nHost: x\r\n",
            "POST /v1/loans HTTP/1.1\r\nHost: %s_:x\r\n",
            "POST /v1/loans HTTP/1.1\r\nHost: x\r\nCookie: my pass=%s\r\n"})
    void neverInTomcatsLogEither(String request, CapturedOutput output) throws Exception {
        var pass = Passes.of("desk-01");
        int before = output.getAll().length();
        try (var fresh = new App(); var socket = new Socket("127.0.0.1", fresh.port())) {
            socket.setSoTimeout(5_000);
            socket.getOutputStream().write((request.formatted(pass) + "Connection: close\r\nContent-Length: 0\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
            var answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(answer).startsWith("HTTP/1.1 4").contains("\"code\"").doesNotContain(pass.substring(8));
        }
        assertThat(output.getAll().substring(before)).contains("Tomcat started").doesNotContain(pass.substring(8));
    }
}
