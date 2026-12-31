package com.engineeringwithspringboot.showcase.topk.desks.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.topk.desks.support.App;
import com.engineeringwithspringboot.showcase.topk.desks.support.FakeDueslip;
import com.engineeringwithspringboot.showcase.topk.desks.support.Postgres;
import com.engineeringwithspringboot.showcase.topk.desks.support.Refused.Code;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeSet;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.JsonNode;

/** The buttons' API, as the gateway calls it: contracts/openapi/stand-in.yaml, and who gets in at all. */
@ExtendWith(OutputCaptureExtension.class)
class DemoApiTest {

    private static FakeDueslip dueslip;
    private static App app;

    @BeforeAll
    static void start() {
        dueslip = new FakeDueslip(Map.of());
        app = App.on(Postgres.fresh(), dueslip);
        Awaitility.await().until(() -> app.ask("GET", "/api/demo/desks", null, App.TOKEN).statusCode() == 200 && app.standing().get("ready").asBoolean());
    }

    @AfterAll
    static void stop() {
        app.close();
        dueslip.close();
    }

    /** Every field of the example, of the same kind, and none besides. */
    @Test
    void anAnswerIsTheContracts() throws IOException {
        app.press("POST", "/api/demo/comparison", null);
        Awaitility.await().until(() -> app.standing().at("/comparison/status").asString().equals("done"));

        assertSameShape("", App.JSON.readTree(Files.readString(Path.of("../contracts/examples/stand-in.json"))), app.standing());
        assertThat(app.standing().get("serverTime").asString()).matches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z");
    }

    private static void assertSameShape(String where, JsonNode expected, JsonNode actual) {
        assertThat(actual.getNodeType()).as(where).isEqualTo(expected.getNodeType());
        if (expected.isObject()) {
            assertThat(new TreeSet<>(actual.propertyNames())).as(where).isEqualTo(new TreeSet<>(expected.propertyNames()));
            expected.propertyNames().forEach(name -> assertSameShape(where + "/" + name, expected.get(name), actual.get(name)));
        } else if (expected.isArray() && !expected.isEmpty() && !actual.isEmpty()) {
            assertSameShape(where + "/0", expected.get(0), actual.get(0));
        }
    }

    @Test
    void theAnswersToLoseAddUpToAHundred() {
        app.press("PUT", "/api/demo/line", "{\"cut\":true}");
        assertThat(app.press("POST", "/api/demo/lost-answers", "{\"count\":60}").get("answersToLose").asInt()).isEqualTo(60);
        assertThat(app.press("POST", "/api/demo/lost-answers", "{\"count\":60}").get("answersToLose").asInt()).isEqualTo(100);
        app.press("PUT", "/api/demo/line", "{\"cut\":false}");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "PUT | lending | {} | loansPerSecond", "PUT | lending | {\"loansPerSecond\":null} | loansPerSecond", "PUT | lending | {\"loansPerSecond\":-1} | loansPerSecond",
            "PUT | lending | {\"loansPerSecond\":2001} | loansPerSecond", "PUT | lending | {\"loansPerSecond\":1.5} | loansPerSecond",
            "PUT | lending | {\"loansPerSecond\":\"12\"} | loansPerSecond", "PUT | lending | {\"loansPerSecond\":99999999999} | loansPerSecond",
            "PUT | lending | {\"loansPerSecond\":1,\"secret\":1} | secret", "PUT | van | {} | outOfReach", "PUT | van | {\"outOfReach\":\"true\"} | outOfReach",
            "PUT | van | {\"outOfReach\":1} | outOfReach", "PUT | line | {} | cut", "PUT | line | [] | body", "PUT | line | {\"cut\": | body",
            "POST | lost-answers | {\"count\":0} | count", "POST | lost-answers | {\"count\":101} | count", "POST | lost-answers | {} | count"})
    void whatIsNotRightIsNamedAndNotRepeated(String method, String button, String body, String field) {
        var answer = app.ask(method, "/api/demo/" + button, body, App.TOKEN);

        assertProblem(answer, 400, "invalid-request");
        assertThat(App.JSON.readTree(answer.body()).get("errors").valueStream().map(e -> e.get("field").asString())).containsExactly(field);
        assertThat(answer.body()).doesNotContain("2001", "99999999999", "\"12\"");
    }

    @Test
    void whoGetsIn() {
        assertProblem(app.ask("GET", "/api/demo/desks", null, null), 401, "caller-unknown");
        assertProblem(app.ask("PUT", "/api/demo/line", "{\"cut\":true}", "guessed-token-of-the-desks"), 401, "caller-unknown");
        for (var path : new String[] {"/api/other", "/api", "/actuator/health", "/api/demonstration"}) {
            assertProblem(app.ask("GET", path, null, App.TOKEN), 403, "caller-not-allowed");
        }
        assertProblem(app.ask("GET", "/api/demo/nothing", null, App.TOKEN), 404, "not-found");
        assertProblem(app.ask("DELETE", "/api/demo/desks", null, App.TOKEN), 405, "method-not-allowed");
        for (var path : new String[] {"/api/demo/../x", "/api/demo;x=1/desks", "/api/demo/%64esks", "/api//demo/desks"}) {
            assertProblem(app.ask("GET", path, null, App.TOKEN), 400, "path-not-plain");
        }
        assertProblem(app.ask("PUT", "/api/demo/line", "\"" + "x".repeat(16 * 1024) + "\"", App.TOKEN), 413, "body-too-large");
        assertThat(app.standing().at("/line/cut").asBoolean()).isFalse();
    }

    /** Whatever Accept says: there is one form of each answer. */
    @ParameterizedTest
    @ValueSource(strings = {"text/html", "garbage", "application/xml"})
    void whatSomebodyWouldRatherHaveChangesNothing(String accept) {
        assertThat(raw("GET /api/demo/desks", "Accept: " + accept, "X-Caller-Token: " + App.TOKEN)).startsWith("HTTP/1.1 200").contains("\"ready\":");
        assertThat(raw("GET /api/demo/nothing", "Accept: " + accept, "X-Caller-Token: " + App.TOKEN)).startsWith("HTTP/1.1 404")
                .contains("\"code\":\"not-found\"");
        assertThat(raw("DELETE /api/demo/desks", "Accept: " + accept, "X-Caller-Token: " + App.TOKEN)).startsWith("HTTP/1.1 405")
                .contains("\"code\":\"method-not-allowed\"");
    }

    /** Tomcat refuses it before any code of ours, and by default writes the whole line into the log. */
    @Test
    void aTokenThatCannotBeReadIsInNoLog(CapturedOutput log) {
        for (var header : new String[] {"X-Caller-Token: SECRETTOKEN\u0001", "X-Caller-Token : SECRETTOKEN", "Authorization: Bearer SECRETTOKEN\u007f"}) {
            assertThat(raw("GET /api/demo/desks", header)).startsWith("HTTP/1.1 400").contains("\"code\":\"invalid-request\"").doesNotContain("SECRET");
        }
        assertThat(log.getAll()).doesNotContain("SECRET");
    }

    /** Written to a raw socket: no client would send these. */
    private static String raw(String requestLine, String... headers) {
        try (var socket = new Socket("127.0.0.1", Integer.parseInt(app.context.getEnvironment().getRequiredProperty("local.server.port")))) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write((requestLine + " HTTP/1.1\r\nHost: a\r\nConnection: close\r\n" + String.join("\r\n", headers) + "\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void theDocsAreTheContractsPaths() throws IOException {
        var docs = App.JSON.readTree(app.ask("GET", "/v3/api-docs", null, App.TOKEN).body());
        Map<String, Map<String, ?>> contract = new Yaml().load(Files.readString(Path.of("../contracts/openapi/stand-in.yaml")));

        assertThat(new TreeSet<>(docs.get("paths").propertyNames())).isEqualTo(new TreeSet<>(contract.get("paths").keySet()));
        assertThat(docs.toString()).contains("comparison-running", "books-unavailable");
    }

    /** contracts/README.md, "Error codes", word for word. */
    @ParameterizedTest
    @EnumSource(Code.class)
    void theErrorTextsAreTheContracts(Code code) throws IOException {
        assertThat(Files.readString(Path.of("../contracts/README.md")).lines()
                .filter(line -> line.startsWith("| `" + code.key() + "` | " + code.status().value() + " |")))
                .singleElement().asString().contains("| " + code.text());
    }

    private static void assertProblem(HttpResponse<String> answer, int status, String code) {
        assertThat(answer.statusCode()).as(answer.body()).isEqualTo(status);
        assertThat(answer.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        assertThat(App.JSON.readTree(answer.body()).get("code").asString()).isEqualTo(code);
    }
}
