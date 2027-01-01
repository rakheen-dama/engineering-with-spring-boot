package com.engineeringwithspringboot.showcase.topk.gateway;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.yaml.snakeyaml.Yaml;

/** Where each path goes: every operation of the three public contracts, asked for at the gateway. */
class RoutesTest extends EdgeTest {

    record Operation(String method, String path, String service) {
    }

    static List<Operation> operations() throws IOException {
        var operations = new ArrayList<Operation>();
        for (var file : List.of("handing-in", "board", "stand-in")) {
            Map<String, Map<String, Map<String, ?>>> contract = new Yaml().load(Files.readString(Path.of("../contracts/openapi/" + file + ".yaml")));
            contract.get("paths").forEach((path, methods) -> methods.forEach((method, item) -> {
                if (item instanceof Map<?, ?> operation && !"gateway".equals(operation.get("x-service"))) {
                    operations.add(new Operation(method.toUpperCase(), path.replace("{window}", "last-60-minutes").replace("{titleId}", "A.b_c:d-1")
                            .replace("{kind}", "hour").replace("{id}", "2026-12-30T13Z"), operation.get("x-service").toString()));
                }
            }));
        }
        assertThat(operations).hasSize(13);
        return operations;
    }

    @ParameterizedTest
    @MethodSource("operations")
    void everyOperationOfTheContractReachesItsServiceUnchanged(Operation operation) {
        var answer = send(request(operation.method(), operation.path()));

        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.headers().firstValue("X-Trace-Id")).isPresent();
        assertThat(answer.headers().allValues("Cache-Control")).containsExactly("no-store");
        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.service()).isEqualTo(operation.service());
        assertThat(forwarded.method()).isEqualTo(operation.method());
        assertThat(forwarded.target()).isEqualTo(operation.path());
        assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly(token(operation.service()));
        assertThat(forwarded.body()).asString().isEqualTo(operation.method().equals("GET") ? "" : "{}");
    }

    @Test
    void aServicesNoPassesThrough() {
        SERVICES.answer(Services.INGEST, exchange -> {
            exchange.getResponseHeaders().add("WWW-Authenticate", "Bearer");
            Services.answer(exchange, 401, "application/problem+json", "{\"code\":\"pass-invalid\"}");
        });

        var response = send(request("POST", LOANS));

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).isEqualTo("{\"code\":\"pass-invalid\"}");
        assertThat(response.headers().allValues("WWW-Authenticate")).containsExactly("Bearer");
    }

    @Test
    void aQueryArrivesAsItMeans() {
        assertThat(get(BOARD + "?limit=5&note=Chlo%C3%A9+%26+co").statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target()).isEqualTo(BOARD + "?limit=5&note=Chlo%C3%A9%20%26%20co");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/v1", "/v1/", "/v1/nothing", "/v1/loans/", "/v1/loans/x", "/v1/board", "/v1/board/", "/v1/board/today/", "/v1/board/today/more",
            "/v1/titles", "/v1/titles/", "/v1/titles/a/more", "/v1/sheets/", "/v1/sheets/day", "/v1/sheets/day/2026-12-29/", "/v1/sheets/day/2026-12-29/pdf",
            "/v1/sheets/day/2026-12-29/csv/more", "/api", "/api/", "/api/nothing", "/api/counting/", "/api/counting/more", "/api/demo", "/api/demo/", "/api/demo/more",
            "/api/demo/desks/desk-01", "/api/docs", "/api/docs/nobody", "/api/docs/loan-counter", "/api/actuator/health", "/api/v3/api-docs", "/v3/api-docs"})
    void whatNobodyOwnsIs404(String path) {
        for (var method : List.of("GET", "POST", "PUT", "DELETE")) {
            assertRefused(send(request(method, path)), 404, "not-found");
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

    /** Every method that the contract doesn't have, on every path that it has: no service hears of it. */
    @ParameterizedTest
    @MethodSource("methodsByPath")
    void whatTheContractDoesNotListIsRefusedHere(Map.Entry<String, Set<String>> path) {
        for (var method : List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")) {
            if (path.getValue().contains(method)) {
                continue;
            }
            var refused = send(request(method, path.getKey()).method(method, BodyPublishers.noBody()));
            assertThat(refused.statusCode()).as("%s %s", method, path.getKey()).isEqualTo(405);
            assertThat(Set.of(refused.headers().firstValue("Allow").orElse("").split(", ?"))).as("Allow").isEqualTo(path.getValue());
            if (!method.equals("HEAD")) {
                assertRefused(refused, 405, "method-not-allowed");
            }
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** A browser asks first whether another site's page may send this. Nothing says that it may, and no service hears of it. */
    @Test
    void anotherSitesPageIsNotLetIn() throws IOException {
        var answer = raw("OPTIONS /api/demo/van", "Origin: http://elsewhere.example",
                "Access-Control-Request-Method: PUT", "Access-Control-Request-Headers: content-type");

        assertThat(answer).startsWith("HTTP/1.1 200").doesNotContainIgnoringCase("Access-Control-Allow");
        assertThat(SERVICES.received).isEmpty();
    }

    /** contracts/README.md, "Timeouts". */
    @Test
    void theDeadlinesAreTheContracts(@Autowired GatewayProperties gateway, @Value("${spring.http.clients.connect-timeout}") Duration connect) {
        assertThat(connect).isEqualTo(Duration.ofSeconds(2));
        assertThat(gateway.exchangeTimeout()).isEqualTo(Duration.ofSeconds(8));
        assertThat(gateway.services()).hasSize(3)
                .hasEntrySatisfying("loan-ingest", s -> assertThat(s.readTimeout()).isEqualTo(Duration.ofSeconds(5)))
                .hasEntrySatisfying("top-titles", s -> assertThat(s.readTimeout()).isEqualTo(Duration.ofSeconds(2)))
                .hasEntrySatisfying("desks", s -> assertThat(s.readTimeout()).isEqualTo(Duration.ofSeconds(5)));
    }
}
