package com.engineeringwithspringboot.showcase.strava.gateway;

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
        Map<String, Map<String, Map<String, ?>>> contract = new Yaml().load(Files.readString(Path.of("../contracts/openapi/public-api.yaml")));
        var operations = new ArrayList<Operation>();
        contract.get("paths").forEach((path, methods) -> methods.forEach((method, item) -> {
            if (item instanceof Map<?, ?> operation && !"gateway".equals(operation.get("x-service"))) {
                operations.add(new Operation(method.toUpperCase(), path.replace("{athleteId}", ADA).replace("{friendId}", BEN)
                        .replace("{activityId}", "01a23067-3580-7000-8000-00000000a0da").replace("{first}", "1000")
                        .replace("{type}", "RIDE"), operation.get("x-service").toString(), !"anyone".equals(operation.get("x-role"))));
            }
        }));
        assertThat(operations).hasSizeGreaterThan(15);
        return operations;
    }

    @ParameterizedTest
    @MethodSource("operations")
    void everyOperationOfTheContractReachesItsServiceUnchanged(Operation operation) {
        var who = operation.needsSomebody() ? ADA : null;

        assertThat(send(request(operation.method(), operation.path(), who)).statusCode()).isEqualTo(200);

        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.service()).isEqualTo(operation.service());
        assertThat(forwarded.method()).isEqualTo(operation.method());
        assertThat(forwarded.target()).isEqualTo(operation.path());
        assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly("token-" + operation.service());
        assertThat(forwarded.headers().get("X-Athlete-Id")).isEqualTo(who == null ? null : List.of(who));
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

    /** Whose path it is, the service compares. */
    @Test
    void aServicesNoPassesThrough() {
        SERVICES.answer(Services.ACTIVITY, exchange -> Services.answer(exchange, 403, "application/problem+json",
                "{\"code\":\"not-yours\"}"));

        var response = send(request("PUT", ACTIVITY, BEN));

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).isEqualTo("{\"code\":\"not-yours\"}");
        assertThat(SERVICES.onlyOne().headers().get("X-Athlete-Id")).containsExactly(BEN);
    }

    @Test
    void aQueryArrivesAsItMeans() {
        assertThat(get("/api/feed?limit=5&cursor=a%2Bb%2F%3D&note=Chlo%C3%A9+%26+co", ADA).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target())
                .isEqualTo("/api/feed?limit=5&cursor=a%2Bb%2F%3D&note=Chlo%C3%A9%20%26%20co");
    }

    /** A form is a body like any other: the service gets the bytes and says no to the type. */
    @Test
    void aFormStaysABody() {
        var form = request("POST", LIVE, ADA).setHeader("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString("title=a&title=b"));

        assertThat(send(form).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target()).isEqualTo(LIVE);
        assertThat(SERVICES.onlyOne().body()).asString().isEqualTo("title=a&title=b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api", "/api/", "/api/nothing", "/api/feed/", "/api/feed/more", "/api/people/ada", "/api/friends/ben/more",
            "/api/athletes/ada/more", "/api/athletes/ada/activities", ACTIVITY + "/", ACTIVITY + "/points", POINTS + "/more",
            ACTIVITY + "/route/more", "/api/live/ada", LIVE + "/more", "/api/leaderboards", "/api/leaderboards/RUN/more",
            "/api/companions/dunja", "/api/companions/dunja/outing/more", "/api/docs", "/api/docs/nobody", "/api/actuator/health",
            "/api/v3/api-docs", "/v3/api-docs"})
    void whatNobodyOwnsIs404(String path) {
        for (var who : new String[] {null, ADA}) {
            for (var method : List.of("GET", "POST", "PUT", "DELETE")) {
                assertRefused(send(request(method, path, who)), 404, "not-found");
            }
        }
        assertThat(SERVICES.received).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/people", "/api/docs/activity-service"})
    void whatIsOnlyToBeReadTakesNothingElse(String path) {
        for (var method : List.of("POST", "PUT", "DELETE")) {
            assertRefused(send(request(method, path, ADA)), 404, "not-found");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** A browser asks first whether another site's page may send this. Nothing says that it may, and no service hears of it. */
    @Test
    void anotherSitesPageIsNotLetIn() throws IOException {
        var answer = raw("OPTIONS /api/feed", "Origin: http://elsewhere.example",
                "Access-Control-Request-Method: POST", "Access-Control-Request-Headers: x-acting-as,content-type");

        assertThat(answer).startsWith("HTTP/1.1 200").doesNotContainIgnoringCase("Access-Control-Allow");
        assertThat(SERVICES.received).isEmpty();
    }

    /** contracts/README.md, "Timeouts". */
    @Test
    void theDeadlinesAreTheContracts(@Value("${spring.http.clients.connect-timeout}") Duration connect,
                                     @Value("${spring.http.clients.read-timeout}") Duration read,
                                     @Value("${gateway.exchange-timeout}") Duration exchange) {
        assertThat(List.of(connect, read, exchange))
                .containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(30));
    }
}
