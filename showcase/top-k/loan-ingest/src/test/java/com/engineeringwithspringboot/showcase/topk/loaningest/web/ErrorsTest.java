package com.engineeringwithspringboot.showcase.topk.loaningest.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.loaningest.support.App;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.App.Reply;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Contract;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Passes;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import java.io.ByteArrayInputStream;
import java.net.Socket;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/** An error has a code for everything, the contract's text, and nothing of what was sent. */
@ExtendWith(OutputCaptureExtension.class)
class ErrorsTest {

    private static final int LIMIT = 65_536;

    private final App app = App.shared();
    private final String pass = Passes.of("desk-01");
    private final String key = UUID.randomUUID().toString();

    @Test
    void theCodesAreTheContracts() {
        var listed = new HashMap<String, String>();
        Pattern.compile("^\\| `([a-z-]+)` \\| ([45]\\d\\d) \\| [^|]+ \\| ([^|]+) \\|", Pattern.MULTILINE)
                .matcher(Contract.read("README.md")).results().forEach(m -> listed.put(m.group(1), m.group(2) + " " + m.group(3)));
        for (var code : Code.values()) {
            assertThat(listed.get(code.key())).as(code.key()).startsWith(code.status().value() + " " + code.text());
        }
    }

    @Test
    void whoIsCallingComesFirst() {
        var none = app.get("/v1/loans");
        assertThat(none.statusCode()).isEqualTo(401);
        assertThat(none.body()).contains("caller-unknown");
        isProblem(app.send(app.request("/v1/loans").setHeader("X-Caller-Token", "not-a-token-of-anybody")), 401, "caller-unknown");
        isProblem(app.send(app.request("/actuator/health")), 403, "caller-not-allowed");
        isProblem(app.send(app.request("/v1/board/today")), 403, "caller-not-allowed");
        isProblem(app.send(app.request("/v1/loans/../board")), 400, "path-not-plain");
        isProblem(app.send(app.request("/v1/loan%73")), 400, "path-not-plain");
    }

    /** contracts/openapi/handing-in.yaml, "Checked in this order": each request is wrong in all that comes later, too. */
    @Test
    void inTheContractsOrder() {
        var tooLarge = BodyPublishers.ofString("x".repeat(LIMIT + 1));
        isProblem(app.send(app.request("/v1/loans").POST(tooLarge)), 401, "pass-invalid");
        isProblem(app.send(app.request("/v1/loans").header("Authorization", "Bearer " + Passes.of("desk-13")).POST(tooLarge)), 403, "desk-blocked");
        isProblem(app.send(app.request("/v1/loans").header("Authorization", "Bearer " + pass).header("Content-Type", "text/plain").POST(tooLarge)),
                415, "unsupported-media-type");
        isProblem(app.send(app.request("/v1/loans").header("Authorization", "Bearer " + pass).header("Content-Type", "application/json").POST(tooLarge)),
                413, "body-too-large");
        var old = Instant.now().minusSeconds(30L * 24 * 3600).toString();
        isInvalid(app.post(pass, "not a key", "{\"loans\":[" + App.loan("a", old) + "]}"), "Idempotency-Key");
        isInvalid(app.post(pass, key, "{\"loans\":[" + App.loan("a", old) + "," + App.loan("a b", old) + "]}"), "loans[1].titleId");
        isProblem(app.post(pass, key, "{\"loans\":[" + App.loan("a", old) + "]}"), 422, "too-old");
    }

    @Test
    void bodiesOfAnySize() {
        var loans = App.loans(Collections.nCopies(500, "a").toArray(String[]::new));
        assertThat(app.post(pass, key, loans + " ".repeat(LIMIT - loans.length())).status()).as("just fits").isEqualTo(202);
        isProblem(app.post(pass, key, loans + " ".repeat(LIMIT - loans.length() + 1)), 413, "body-too-large");
        var unknownLength = BodyPublishers.ofInputStream(() -> new ByteArrayInputStream((loans + " ".repeat(LIMIT)).getBytes(StandardCharsets.UTF_8)));
        isProblem(app.send(app.request("/v1/loans").header("Authorization", "Bearer " + pass).header("Idempotency-Key", key)
                .header("Content-Type", "application/json").POST(unknownLength)), 413, "body-too-large");
        isInvalid(app.post(pass, key, App.loans(Collections.nCopies(501, "a").toArray(String[]::new))), "loans");
    }

    @Test
    void whatIsNotAsTheApiDescribesIt() {
        var now = Instant.now().toString();
        isInvalid(app.post(pass, key, "{\"loans\": "), "body");
        isInvalid(app.post(pass, key, ""), "body");
        isInvalid(app.post(pass, key, "null"), "body");
        isInvalid(app.post(pass, key, App.loans("a") + "{}"), "body");
        isInvalid(app.post(pass, key, "{}"), "loans");
        isInvalid(app.post(pass, key, "[" + App.loan("a", now) + "]"), "body");
        isInvalid(app.post(pass, key, "{\"loans\":[" + App.loan("a", now).replace("}", ",\"borrower\":\"b-17\"}") + "]}"), "loans[0].borrower");
        isInvalid(app.post(pass, key, "{\"loans\":[" + App.loan("a", now) + "],\"desk\":\"desk-02\"}"), "desk");
        isInvalid(app.post(pass, key, "{\"loans\":[{\"titleId\":7,\"loanedAt\":\"" + now + "\"}]}"), "loans[0].titleId");
        isInvalid(app.post(pass, key, "{\"loans\":[{\"titleId\":\"a\",\"loanedAt\":1798639200000}]}"), "loans[0].loanedAt");
        isInvalid(app.post(pass, key, "{\"loans\":[null]}"), "loans[0]");
        isInvalid(app.send(app.request("/v1/loans").header("Authorization", "Bearer " + pass).header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(App.loans("a")))), "Idempotency-Key");
    }

    /** Only the last one would count, and the loans of the others be gone behind a 202. */
    @Test
    void aFieldThatIsThereTwice() {
        var now = Instant.now().toString();
        var a = App.loan("a", now);
        isInvalid(app.post(pass, key, "{\"loans\":[" + a + "],\"loans\":[" + App.loan("b", now) + "]}"), "loans");
        isInvalid(app.post(pass, key, "{\"loans\":[" + a + "],\"loans\":[" + a + "]}"), "loans");
        isInvalid(app.post(pass, key, "{\"loans\":null,\"loans\":[" + a + "]}"), "loans");
        isInvalid(app.post(pass, key, "{\"loans\":[" + a + "," + a.replace("}", ",\"titleId\":\"b\"}") + "]}"), "loans[1].titleId");
        isInvalid(app.post(pass, key, "{\"loans\":[" + a.replace("}", ",\"loanedAt\":\"" + now + "\"}") + "]}"), "loans[0].loanedAt");
        assertThat(app.post(pass, key, "{\"loans\":[" + a + "," + a + "]}").status()).as("the same book twice").isEqualTo(202);
    }

    /** 21,000 empty loans fit into 64 KB. The answer names what is wrong with a few of them. */
    @Test
    void aSmallAnswerToALotOfNonsense() {
        var nonsense = app.post(pass, key, "{\"loans\":[" + String.join(",", Collections.nCopies(21_000, "{}")) + "]}");
        isInvalid(nonsense, "loans");
        assertThat(nonsense.text().length()).isLessThan(1_000);
        assertThat(app.post(pass, key, "{\"loans\":[" + String.join(",", Collections.nCopies(500, "{}")) + "]}").text().length()).isLessThan(4_000);
    }

    @Test
    void nothingThatWasSentComesBack(CapturedOutput output) {
        var secret = "somebodys-secret";
        for (var reply : new Reply[] {
                app.send(app.request("/v1/loans/" + secret).header("Authorization", "Bearer " + pass)),
                app.send(app.request("/v1/loans").header("Authorization", "Bearer " + pass).method("SOMEBODYS-SECRET", BodyPublishers.noBody())),
                app.send(app.request("/v1/loans").header("Authorization", "Bearer " + pass).header("Content-Type", "text/" + secret)
                        .POST(BodyPublishers.ofString(secret))),
                app.post(pass, secret + " ", "{\"loans\":[{\"titleId\":\"/" + secret + "\",\"loanedAt\":\"" + secret + "\"}]}"),
                app.post(pass, key, "{\"loans\":\"" + secret + "\"}"),
                app.post(pass, key, secret)}) {
            assertThat(reply.status()).isBetween(400, 499);
            assertThat(reply.text().toLowerCase()).contains("\"code\"").doesNotContain(secret, "/v1", "jackson", "java");
        }
        isProblem(app.send(app.request("/v1/loans").header("Authorization", "Bearer " + pass).GET()), 405, "method-not-allowed");
        isProblem(app.send(app.request("/v1/loans/").header("Authorization", "Bearer " + pass).GET()), 404, "not-found");
        assertThat(output.getAll().toLowerCase()).doesNotContain(secret, "unexpected error");
    }

    /** Refused by Tomcat, before Spring sees it. */
    @Test
    void headersThatAreTooLarge() throws Exception {
        try (var socket = new Socket("127.0.0.1", app.port())) {
            socket.setSoTimeout(5_000);
            socket.getOutputStream().write(("POST /v1/loans HTTP/1.1\r\nHost: x\r\nX-Long: " + "x".repeat(20_000) + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            var answer = new String(socket.getInputStream().readNBytes(400), StandardCharsets.UTF_8);
            assertThat(answer).startsWith("HTTP/1.1 431").contains("headers-too-large");
        }
    }

    private static void isProblem(Reply reply, int status, String code) {
        assertThat(reply.status()).as(reply.text()).isEqualTo(status);
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(reply.headers().firstValue("Retry-After").orElse(null)).isEqualTo(status == 503 ? "1" : null);
    }

    private static void isInvalid(Reply reply, String field) {
        isProblem(reply, 400, "invalid-request");
        assertThat(reply.body().required("errors").valueStream().map(e -> e.required("field")).map(JsonNode::asString)).contains(field);
    }
}
