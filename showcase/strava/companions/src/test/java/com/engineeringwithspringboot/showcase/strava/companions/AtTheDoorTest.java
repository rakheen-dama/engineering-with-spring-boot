package com.engineeringwithspringboot.showcase.strava.companions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.strava.companions.support.App;
import com.engineeringwithspringboot.showcase.strava.companions.support.PublicApi;
import com.engineeringwithspringboot.showcase.strava.companions.support.Refused.Code;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** Ready on its own, whoever else is there; and only the gateway gets in. */
class AtTheDoorTest {

    @TempDir
    static Path folder;
    private static PublicApi api;
    private static App app;

    @BeforeAll
    static void start() {
        api = new PublicApi();
        api.instead = request -> PublicApi.Reply.problem(502, "upstream-unavailable");
        app = new App(api, folder);
    }

    @AfterAll
    static void close() {
        app.close();
        api.close();
    }

    @Test
    void readyAndNotSeededWhileFellmarkIsAway() {
        var health = App.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + app.port("local.management.port")
                + "/actuator/health/readiness")));
        assertThat(health.body()).contains("\"status\":\"UP\"");
        assertThat(app.companions().get("seeded").asBoolean()).isFalse();
        assertThat(app.companions().get("items")).extracting(one -> one.at("/athlete/name").asString())
                .containsExactly("Dunja", "Emil", "Farah", "Goran", "Hana");
        assertThat(app.send("GET", "/v3/api-docs", null).body()).contains("/api/companions/{athleteId}/outing");
    }

    @Test
    void onlyTheGatewayGetsIn() {
        assertRefused(App.send(app.request("GET", "/api/companions", null)), 401, "caller-unknown");
        assertRefused(App.send(app.request("GET", "/api/companions", null).header("X-Caller-Token", "guessed-guessed-guessed")), 401,
                "caller-unknown");
        assertRefused(app.send("GET", "/actuator/health", null), 403, "caller-not-allowed");
        assertRefused(app.send("GET", "/api/companions/%2e%2e/x", null), 400, "path-not-plain");
        assertRefused(app.send("GET", "/api/nothing", null), 404, "not-found");
        assertRefused(app.send("PUT", "/api/companions", "{}"), 405, "method-not-allowed");
        assertRefused(app.send("POST", "/api/companions/dunja/outing", "{\"minutes\":5" + " ".repeat(70_000) + "}"), 413, "body-too-large");
        assertRefused(App.send(app.request("POST", "/api/companions/dunja/outing", "minutes=5").header("X-Caller-Token", App.TOKEN)
                .setHeader("Content-Type", "text/plain")), 415, "unsupported-media-type");
    }

    @ParameterizedTest
    @EnumSource(Code.class)
    void theTextsAreTheContracts(Code code) throws IOException {
        assertThat(Files.readString(Path.of("../contracts/README.md")).lines()
                .filter(line -> line.startsWith("| `" + code.key() + "` | " + code.status().value() + " |")))
                .singleElement().asString().contains("| " + code.text());
    }

    /** Spring would take the words "${GATEWAY_TO_...}" for the token, and then so could anybody. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "too-short", "${ANOTHER_VARIABLE_NOT_SET}"})
    void withoutATokenItDoesNotStart(String token) {
        var settings = new ArrayList<>(List.of("--PORT=0", "--MANAGEMENT_PORT=0", "--LOG_FORMAT=", "--JOURNAL_DIR=" + folder.resolve("none"),
                "--FELLMARK_URL=" + api.uri(), "--management.tracing.export.enabled=false"));
        if (token != null) {
            settings.add("--GATEWAY_TO_COMPANIONS_TOKEN=" + token);
        }
        assertThatThrownBy(() -> new SpringApplicationBuilder(CompanionsApplication.class).properties("spring.config.name=companions")
                .run(settings.toArray(String[]::new)).close()).rootCause().hasMessageContaining("callers.gateway needs a token");
    }

    private static void assertRefused(HttpResponse<String> answer, int status, String code) {
        assertThat(answer.statusCode()).isEqualTo(status);
        assertThat(answer.body()).contains("\"code\":\"" + code + "\"", "\"status\":" + status);
        assertThat(answer.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
    }
}
