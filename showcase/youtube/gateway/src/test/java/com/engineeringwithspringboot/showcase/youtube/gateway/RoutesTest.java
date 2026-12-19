package com.engineeringwithspringboot.showcase.youtube.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.yaml.snakeyaml.Yaml;

/** Where each path goes, and for whom: every operation of the public contract, asked for at the gateway. */
class RoutesTest extends EdgeTest {

    record Operation(String method, String path, String service, boolean needsSomebody) {
    }

    static List<Operation> operations() throws IOException {
        Map<String, Map<String, Map<String, Map<String, ?>>>> contract =
                new Yaml().load(Files.readString(Path.of("../contracts/openapi/public-api.yaml")));
        var operations = new ArrayList<Operation>();
        contract.get("paths").forEach((path, methods) -> methods.forEach((method, operation) -> {
            if (!"gateway".equals(operation.get("x-service"))) {
                operations.add(new Operation(method.toUpperCase(), path.replace("{id}", CLIP).replace("{part}", "3")
                        .replace("{bench}", "kiln-lane"), operation.get("x-service").toString(),
                        !"anyone".equals(operation.get("x-role"))));
            }
        }));
        assertThat(operations).hasSizeGreaterThan(15);
        return operations;
    }

    @ParameterizedTest
    @MethodSource("operations")
    void everyOperationOfTheContractReachesItsServiceUnchanged(Operation operation) {
        var who = operation.needsSomebody() ? MARA : null;

        assertThat(send(request(operation.method(), operation.path(), who)).statusCode()).isEqualTo(200);

        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.service()).isEqualTo(operation.service());
        assertThat(forwarded.method()).isEqualTo(operation.method());
        assertThat(forwarded.target()).isEqualTo(operation.path());
        assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly("token-" + operation.service());
        assertThat(forwarded.headers().get("X-User-Id")).isEqualTo(who == null ? null : List.of(who));
        assertThat(forwarded.body()).asString().isEqualTo(operation.method().equals("GET") ? "" : "{}");
    }

    @ParameterizedTest
    @MethodSource("operations")
    void whoeverIsNobodyDoesNotGetThrough(Operation operation) {
        if (operation.needsSomebody()) {
            assertRefused(send(request(operation.method(), operation.path(), null)), 401, "not-signed-in");
            assertThat(SERVICES.received).isEmpty();
        }
    }

    /** What a learner may not do is video-service's to say: it knows the people. */
    @Test
    void aServicesNoPassesThrough() {
        SERVICES.answer(Services.VIDEO, exchange -> Services.answer(exchange, 403, "application/problem+json",
                "{\"code\":\"makers-only\"}"));

        var response = get("/api/uploads", INES);

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).isEqualTo("{\"code\":\"makers-only\"}");
        assertThat(SERVICES.onlyOne().headers().get("X-User-Id")).containsExactly(INES);
    }

    @Test
    void aQueryArrivesAsItMeans() {
        assertThat(get("/api/bench/clips?limit=5&cursor=a%2Bb%2F%3D&note=Chlo%C3%A9+%26+co", MARA).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target())
                .isEqualTo("/api/bench/clips?limit=5&cursor=a%2Bb%2F%3D&note=Chlo%C3%A9%20%26%20co");
    }

    /** A form is a body like any other: the service gets the bytes and says no to the type. */
    @Test
    void aFormStaysABody() {
        var form = request("POST", "/api/uploads", MARA).setHeader("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString("title=a&title=b"));

        assertThat(send(form).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target()).isEqualTo("/api/uploads");
        assertThat(SERVICES.onlyOne().body()).asString().isEqualTo("title=a&title=b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api", "/api/", "/api/nothing", "/api/shelf/", "/api/shelf/more", "/api/people/mara", "/api/bench",
            "/api/benches", "/api/benches/kiln-lane", "/api/clips", "/api/clips/" + CLIP + "/", "/api/clips/" + CLIP + "/published",
            "/api/clips/" + CLIP + "/start", "/api/clips/" + CLIP + "/steps/more", "/api/clips/" + CLIP + "/watch/more",
            "/api/uploads/" + CLIP + "/parts", "/api/uploads/" + CLIP + "/parts/1/more", "/api/internal/clips/waiting",
            "/api/storage-events", "/api/docs", "/api/docs/nobody", "/api/actuator/health", "/internal",
            "/internal/clips/waiting", "/internal/clips/" + CLIP + "/start", "/internal/clips/" + CLIP + "/published",
            "/storage-events", "/v3/api-docs", "/v/token/1/" + CLIP + "/master.m3u8"})
    void whatNobodyOwnsIs404(String path) {
        for (var who : new String[] {null, MARA}) {
            for (var method : List.of("GET", "POST", "PUT", "DELETE")) {
                assertRefused(send(request(method, path, who)), 404, "not-found");
            }
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** Two lines of the table name a method. */
    @ParameterizedTest
    @ValueSource(strings = {"/api/people", "/api/clips/" + CLIP + "/steps", "/api/docs/video-service"})
    void whatIsOnlyToBeReadTakesNothingElse(String path) {
        for (var method : List.of("POST", "PUT", "DELETE")) {
            assertRefused(send(request(method, path, MARA)), 404, "not-found");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** A browser asks first whether another site's page may send this. Nothing says that it may, and no service hears of it. */
    @Test
    void anotherSitesPageIsNotLetIn() throws IOException {
        var answer = raw("OPTIONS /api/uploads", "Origin: http://elsewhere.example",
                "Access-Control-Request-Method: POST", "Access-Control-Request-Headers: x-acting-as,content-type");

        assertThat(answer).startsWith("HTTP/1.1 200").doesNotContainIgnoringCase("Access-Control-Allow");
        assertThat(SERVICES.received).isEmpty();
    }

    /** contracts/README.md, "Timeouts": finishing an upload takes up to 8 s in video-service. */
    @Test
    void theDeadlinesAreTheContracts(@Value("${spring.http.clients.connect-timeout}") Duration connect,
                                     @Value("${spring.http.clients.read-timeout}") Duration read) {
        assertThat(connect).isEqualTo(Duration.ofSeconds(1));
        assertThat(read).isEqualTo(Duration.ofSeconds(10));
    }
}
