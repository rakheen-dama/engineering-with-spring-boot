package com.engineeringwithspringboot.showcase.uber.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.yaml.snakeyaml.Yaml;

/** Where each path goes, and for whom: every operation of the public contract, asked for at the gateway. */
class RoutesTest extends EdgeTest {

    record Operation(String method, String path, String service, String role) {

        /** Somebody who may; null where nobody has to be anybody. */
        String who() {
            return role.equals("anyone") ? null : someone();
        }

        String someone() {
            return role.equals("dispatcher") ? GWEN : ADA;
        }
    }

    static List<Operation> operations() throws IOException {
        Map<String, Map<String, Map<String, ?>>> contract = new Yaml().load(Files.readString(Path.of("../contracts/openapi/public-api.yaml")));
        var operations = new ArrayList<Operation>();
        contract.get("paths").forEach((path, methods) -> methods.forEach((method, item) -> {
            if (item instanceof Map<?, ?> operation && !"gateway".equals(operation.get("x-service"))) {
                operations.add(new Operation(method.toUpperCase(), path.replace("/api/rides/{rideId}", RIDE)
                        .replace("{offerId}", "5f0c1c5e-7a0b-4a51-9d0c-3f1c2b7a9e10").replace("{partner}", "maps"),
                        operation.get("x-service").toString(), operation.get("x-role").toString()));
            }
        }));
        assertThat(operations).hasSize(25);
        return operations;
    }

    @ParameterizedTest
    @MethodSource("operations")
    void everyOperationOfTheContractReachesItsServiceUnchanged(Operation operation) {
        var who = operation.who();

        assertThat(send(request(operation.method(), operation.path(), who)).statusCode()).isEqualTo(200);

        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.service()).isEqualTo(operation.service());
        assertThat(forwarded.method()).isEqualTo(operation.method());
        assertThat(forwarded.target()).isEqualTo(operation.path());
        assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly(token(operation.service()));
        assertThat(forwarded.headers().get("X-User-Id")).isEqualTo(who == null ? null : List.of(who));
        assertThat(forwarded.body()).asString().isEqualTo(operation.method().equals("GET") ? "" : "{}");
    }

    @ParameterizedTest
    @MethodSource("operations")
    void whoeverIsNobodyDoesNotGetThrough(Operation operation) {
        if (operation.who() != null) {
            assertRefused(send(request(operation.method(), operation.path(), null)), 401, "not-signed-in");
            assertThat(SERVICES.received).isEmpty();
        }
    }

    @ParameterizedTest
    @MethodSource("operations")
    void whatIsTheDispatchersIsNobodyElses(Operation operation) {
        if (operation.role().equals("dispatcher")) {
            for (var who : List.of(ADA, "dee", "gwen-2", "gwe")) {
                assertRefused(send(request(operation.method(), operation.path(), who)), 403, "dispatchers-only");
            }
            assertThat(SERVICES.received).isEmpty();
        }
    }

    /** Whose ride it is, the service compares. */
    @Test
    void aServicesNoPassesThrough() {
        SERVICES.answer(Services.RIDE, exchange -> Services.answer(exchange, 404, "application/problem+json",
                "{\"code\":\"not-found\"}"));

        var response = send(request("POST", RIDE + "/cancel", BEN));

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).isEqualTo("{\"code\":\"not-found\"}");
        assertThat(SERVICES.onlyOne().headers().get("X-User-Id")).containsExactly(BEN);
    }

    @Test
    void aQueryArrivesAsItMeans() {
        assertThat(get("/api/rides?limit=5&cursor=a%2Bb%2F%3D&note=Chlo%C3%A9+%26+co", ADA).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target())
                .isEqualTo("/api/rides?limit=5&cursor=a%2Bb%2F%3D&note=Chlo%C3%A9%20%26%20co");
    }

    /** A form is a body like any other: the service gets the bytes and says no to the type. */
    @Test
    void aFormStaysABody() {
        var form = request("POST", POSITION, ADA).setHeader("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString("title=a&title=b"));

        assertThat(send(form).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target()).isEqualTo(POSITION);
        assertThat(SERVICES.onlyOne().body()).asString().isEqualTo("title=a&title=b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api", "/api/", "/api/nothing", "/api/me/", "/api/me/more", "/api/fares/x", "/api/rides/", RIDE + "/", RIDE + "/more",
            RIDE + "/car/more", "/api/rides/current/more", "/api/driver/", "/api/driver/more", "/api/driver/offers", "/api/driver/offers/x/more",
            POSITION + "/more", "/api/driver/push/more", "/api/dispatch", "/api/dispatch/more", "/api/dispatch/rides/x", "/api/city/more",
            "/api/city/people/ada", "/api/city/partners", "/api/city/partners/maps/more", "/api/docs", "/api/docs/nobody",
            "/api/docs/matching-service", "/api/actuator/health", "/api/v3/api-docs", "/api/internal/drivers/nearby", "/v3/api-docs"})
    void whatNobodyOwnsIs404(String path) {
        for (var who : new String[] {null, ADA, GWEN}) {
            for (var method : List.of("GET", "POST", "PUT", "DELETE")) {
                assertRefused(send(request(method, path, who)), 404, "not-found");
            }
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** By path: the methods that the contract has there. */
    static Set<Map.Entry<String, Set<String>>> methodsByPath() throws IOException {
        var methods = new TreeMap<String, Set<String>>();
        operations().forEach(operation -> methods.computeIfAbsent(operation.path(), path -> new TreeSet<>()).add(operation.method()));
        Services.ROUTED.forEach(service -> methods.put("/api/docs/" + service, Set.of("GET")));
        return methods.entrySet();
    }

    /**
     * Every method that the contract doesn't have, on every path that it has: no service hears of it. HEAD above all, which servers
     * answer as if it were GET: for the push stream that was ten minutes of a place for somebody who had long gone.
     */
    @ParameterizedTest
    @MethodSource("methodsByPath")
    void whatTheContractDoesNotListIsRefusedHere(Map.Entry<String, Set<String>> path) {
        for (var method : List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")) {
            if (path.getValue().contains(method)) {
                continue;
            }
            for (var who : new String[] {null, ADA, GWEN}) {
                var refused = send(request(method, path.getKey(), who).method(method, BodyPublishers.noBody()));
                assertThat(refused.statusCode()).as("%s %s as %s", method, path.getKey(), who).isEqualTo(405);
                assertThat(Set.of(refused.headers().firstValue("Allow").orElse("").split(", ?"))).as("Allow").isEqualTo(path.getValue());
                if (!method.equals("HEAD")) {
                    assertRefused(refused, 405, "method-not-allowed");
                }
            }
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** A browser asks first whether another site's page may send this. Nothing says that it may, and no service hears of it. */
    @Test
    void anotherSitesPageIsNotLetIn() throws IOException {
        var answer = raw("OPTIONS /api/rides", "Origin: http://elsewhere.example",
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
