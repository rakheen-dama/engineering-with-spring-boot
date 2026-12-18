package com.engineeringwithspringboot.showcase.digitalwallet.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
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

/** Where each path goes, and for whom: every operation of the contracts' OpenAPI files, asked for at the gateway. */
class RoutesTest extends EdgeTest {

    record Operation(String method, String path, String service, String role) {
    }

    static List<Operation> operations() throws IOException {
        var operations = new ArrayList<Operation>();
        for (var file : List.of("public-api.yaml", "demo-api.yaml")) {
            Map<String, Map<String, Map<String, ?>>> paths = new Yaml().<Map<String, Map<String, Map<String, Map<String, ?>>>>>load(
                    Files.readString(Path.of("../contracts/openapi", file))).get("paths");
            paths.forEach((path, methods) -> methods.forEach((method, operation) -> {
                if (!"gateway".equals(operation.get("x-service"))) {
                    operations.add(new Operation(method.toUpperCase(), path.replace("{handle}", "ada-b")
                            .replace("{id}", "x_0123456789abcdefABCDEFgh"), operation.get("x-service").toString(),
                            operation.get("x-role").toString()));
                }
            }));
        }
        assertThat(operations).hasSizeGreaterThan(25);
        return operations;
    }

    @ParameterizedTest
    @MethodSource("operations")
    void everyOperationOfTheContractsReachesItsServiceUnchanged(Operation operation) {
        var who = switch (operation.role()) {
            case "person" -> ADA;
            case "operator" -> OPERATOR;
            default -> null;
        };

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
    void nobodyElseGetsThrough(Operation operation) {
        if (operation.role().equals("anyone")) {
            return;
        }
        var wrong = operation.role().equals("person") ? OPERATOR : ADA;

        assertRefused(send(request(operation.method(), operation.path(), null)), 401, "not-signed-in");
        assertRefused(send(request(operation.method(), operation.path(), wrong)), 403, "wrong-role");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void aQueryArrivesAsItMeans() {
        assertThat(get("/api/movements?limit=5&cursor=a%2Bb%2F%3D&note=Chlo%C3%A9+%26+co", ADA).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target())
                .isEqualTo("/api/movements?limit=5&cursor=a%2Bb%2F%3D&note=Chlo%C3%A9%20%26%20co");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api", "/api/", "/api/nothing", "/api/wallet/", "/api/wallet/more", "/api/books", "/api/books/x",
            "/api/internal/postings", "/api/people", "/api/people/ada-b/wallet", "/api/switcher", "/api/docs/nobody",
            "/api/top-ups/tu_a/more", "/webhooks", "/webhooks/payments", "/webhooks/other", "/internal/postings",
            "/internal/totals", "/v1/charges", "/v3/api-docs"})
    void whatNobodyOwnsIs404(String path) {
        for (var who : new String[] {null, ADA, OPERATOR}) {
            assertRefused(get(path, who), 404, "not-found");
        }
        if (!List.of("/api/people", "/webhooks/payments").contains(path)) {      // these two are POST only
            assertRefused(send(request("POST", path, ADA)), 404, "not-found");
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** A browser asks first whether another site's page may send this. Nothing says that it may, and no service hears of it. */
    @Test
    void anotherSitesPageIsNotLetIn() throws IOException {
        var answer = raw("OPTIONS /api/transfers", "Origin: http://elsewhere.example",
                "Access-Control-Request-Method: POST", "Access-Control-Request-Headers: x-acting-as,content-type");

        assertThat(answer).startsWith("HTTP/1.1 200").doesNotContainIgnoringCase("Access-Control-Allow");
        assertThat(SERVICES.received).isEmpty();
    }

    @Test
    void theDocsAreTheServicesOwnWithoutWhatTheGatewayDoesNotRoute() {
        for (var service : Services.NAMES) {
            SERVICES.reset();
            SERVICES.answer(service, exchange -> Services.json(exchange, 200, """
                    {"openapi":"3.1.0","servers":[{"url":"http://inside:31101"}],
                     "paths":{"/api/wallet":{"get":{}},"/webhooks/payments":{"post":{}},"/internal/postings":{"post":{}},
                              "/v1/charges":{"post":{}}},"components":{"schemas":{"Caf\u00e9":{}}}}"""));

            var docs = get("/api/docs/" + service, null);

            assertThat(docs.statusCode()).isEqualTo(200);
            assertThat(docs.headers().firstValue("Content-Type")).hasValueSatisfying(
                    type -> assertThat(type).startsWith("application/json"));
            assertThat(docs.body()).contains("/api/wallet", "/webhooks/payments", "\"openapi\":\"3.1.0\"", "Caf\u00e9",
                    "\"servers\":[{\"url\":\"/\"}]").doesNotContain("/internal", "/v1/", "inside");
            var forwarded = SERVICES.onlyOne();
            assertThat(forwarded.target()).isEqualTo("/v3/api-docs");
            assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly("token-" + service);
            assertThat(forwarded.headers().get("X-User-Id")).isNull();
        }
    }

    @Test
    void docsThatAreSwitchedOffAre404() {
        SERVICES.answer("wallet-service", exchange -> Services.json(exchange, 404, "{\"code\":\"not-found\"}"));

        var docs = get("/api/docs/wallet-service", null);
        assertThat(docs.statusCode()).isEqualTo(404);
        assertThat(docs.body()).isEqualTo("{\"code\":\"not-found\"}");
    }

    /** PLAN.md, "Timeouts": a cash-out takes at most 22 s in funding-service. */
    @Test
    void theDeadlineIsThePlans(@Value("${spring.http.clients.read-timeout}") Duration deadline) {
        assertThat(deadline).isEqualTo(Duration.ofSeconds(25));
    }
}
