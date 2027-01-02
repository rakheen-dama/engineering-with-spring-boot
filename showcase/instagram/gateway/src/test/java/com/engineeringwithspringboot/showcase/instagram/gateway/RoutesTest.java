package com.engineeringwithspringboot.showcase.instagram.gateway;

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

    private static final String POSTED = "0198a3b2-7c00-7000-8000-00000000a0da";

    record Operation(String method, String path, String service) {
    }

    /** What the gateway forwards. Nothing of it is for anyone: each needs a person, or the draft's owner, which its service checks. */
    static List<Operation> operations() throws IOException {
        Map<String, Map<String, Map<String, ?>>> contract = new Yaml().load(Files.readString(Path.of("../contracts/openapi/public-api.yaml")));
        var operations = new ArrayList<Operation>();
        contract.get("paths").forEach((path, methods) -> methods.forEach((method, item) -> {
            if (item instanceof Map<?, ?> operation && !"gateway".equals(operation.get("x-service"))) {
                assertThat(operation.get("x-role")).as("%s %s", method, path).isIn("person", "owner");
                operations.add(new Operation(method.toUpperCase(), path.replace("/api/drafts/{draftId}", DRAFT).replace("{part}", "3")
                        .replace("{postId}", POSTED).replace("{personId}", "the-gallery"), operation.get("x-service").toString()));
            }
        }));
        assertThat(operations).hasSize(18);
        return operations;
    }

    @ParameterizedTest
    @MethodSource("operations")
    void everyOperationOfTheContractReachesItsServiceUnchanged(Operation operation) {
        assertThat(send(request(operation.method(), operation.path(), ANA)).statusCode()).isEqualTo(200);

        var forwarded = SERVICES.onlyOne();
        assertThat(forwarded.service()).isEqualTo(operation.service());
        assertThat(forwarded.method()).isEqualTo(operation.method());
        assertThat(forwarded.target()).isEqualTo(operation.path());
        assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly(token(operation.service()));
        assertThat(forwarded.headers().get("X-User-Id")).containsExactly(ANA);
        assertThat(forwarded.body()).asString().isEqualTo(operation.method().equals("GET") ? "" : "{}");
    }

    @ParameterizedTest
    @MethodSource("operations")
    void whoeverIsNobodyDoesNotGetThrough(Operation operation) {
        assertRefused(send(request(operation.method(), operation.path(), null)), 401, "not-signed-in");
        assertRefused(send(request(operation.method(), operation.path(), "fan-01")), 401, "person-unknown");
        assertThat(SERVICES.received).isEmpty();
    }

    /** What announcing needs besides its body, and what its answer says besides its own. */
    @Test
    void theKeyOfAnAnnouncementArrivesAndSoDoesItsStatus() {
        SERVICES.answer(Services.POST, exchange -> Services.json(exchange, 201, "{\"status\":\"uploading\"}"));

        var announced = send(request("POST", "/api/drafts", BEN).header("Idempotency-Key", "one-press-of-the-button"));

        assertThat(announced.statusCode()).isEqualTo(201);
        assertThat(announced.body()).isEqualTo("{\"status\":\"uploading\"}");
        assertThat(SERVICES.onlyOne().headers().get("Idempotency-Key")).containsExactly("one-press-of-the-button");
    }

    @Test
    void anAnswerWithoutABodyStaysOne() {
        SERVICES.answer(Services.POST, exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });

        var discarded = send(request("DELETE", DRAFT, BEN).method("DELETE", BodyPublishers.noBody()));

        assertThat(discarded.statusCode()).isEqualTo(204);
        assertThat(discarded.body()).isEmpty();
    }

    /** Whose draft it is, the service compares. */
    @Test
    void aServicesNoPassesThrough() {
        SERVICES.answer(Services.POST, exchange -> Services.answer(exchange, 404, "application/problem+json",
                "{\"code\":\"not-found\"}"));

        var response = send(request("POST", DRAFT + "/finish", BEN));

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).isEqualTo("{\"code\":\"not-found\"}");
        assertThat(SERVICES.onlyOne().headers().get("X-User-Id")).containsExactly(BEN);
    }

    @Test
    void aQueryArrivesAsItMeans() {
        assertThat(get("/api/feed?limit=5&cursor=a%2Bb%2F%3D&note=Chlo%C3%A9+%26+co", ANA).statusCode()).isEqualTo(200);

        assertThat(SERVICES.onlyOne().target())
                .isEqualTo("/api/feed?limit=5&cursor=a%2Bb%2F%3D&note=Chlo%C3%A9%20%26%20co");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api", "/api/", "/api/nothing", "/api/people/", "/api/people/ben/", "/api/people/ben/more", "/api/people/ben/follow/more",
            "/api/people/ben/posts/more", "/api/people/ben/followers", "/api/posts", "/api/posts/", "/api/posts/" + POSTED + "/", "/api/posts/" + POSTED + "/more",
            "/api/posts/" + POSTED + "/copies/more", "/api/feed/", "/api/feed/more", "/api/feed/newest/more", "/api/drafts/", DRAFT + "/",
            DRAFT + "/more", DRAFT + "/ready", DRAFT + "/parts", DRAFT + "/parts/", DRAFT + "/parts/3/more", ADDRESSES + "/more", DRAFT + "/steps/more",
            "/api/docs", "/api/docs/nobody", "/api/docs/feed-api", "/api/docs/feed-worker", "/api/actuator/health", "/api/v3/api-docs",
            "/api/internal/posts", "/api/internal/people", "/api/internal/drafts", "/api/storage-events", "/v3/api-docs"})
    void whatNobodyOwnsIs404(String path) {
        for (var who : new String[] {null, ANA}) {
            for (var method : List.of("GET", "POST", "PUT", "DELETE")) {
                assertRefused(send(request(method, path, who)), 404, "not-found");
            }
        }
        assertThat(SERVICES.received).isEmpty();
    }

    /** What services say to each other, and storage to processing-service (contracts/openapi/internal-api.yaml): no way leads there. */
    @Test
    void nothingInternalCanBeReached() throws IOException {
        Map<String, Map<String, ?>> internal = new Yaml().load(Files.readString(Path.of("../contracts/openapi/internal-api.yaml")));
        var paths = internal.get("paths").keySet();
        assertThat(paths).isNotEmpty().allMatch(path -> path.startsWith("/internal/") || path.equals("/storage-events"));

        for (var path : paths) {
            var asked = path.replaceAll("\\{[^}]*}", POSTED);
            for (var method : List.of("GET", "POST", "PUT", "DELETE")) {
                var answer = send(request(method, asked, ANA).header("X-Caller-Token", token(Services.POST)));
                if (method.equals("GET")) {
                    assertThat(answer.body()).as("like any address that isn't a file: the page").contains("<div id=\"root\">");
                } else {
                    assertThat(answer.statusCode()).as("%s %s", method, asked).isBetween(400, 499);
                }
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

    /** Every method that the contract doesn't have, on every path that it has: no service hears of it, of a HEAD neither. */
    @ParameterizedTest
    @MethodSource("methodsByPath")
    void whatTheContractDoesNotListIsRefusedHere(Map.Entry<String, Set<String>> path) {
        for (var method : List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")) {
            if (path.getValue().contains(method)) {
                continue;
            }
            for (var who : new String[] {null, ANA}) {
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
        var answer = raw("OPTIONS /api/drafts", "Origin: http://elsewhere.example",
                "Access-Control-Request-Method: POST", "Access-Control-Request-Headers: x-acting-as,content-type");

        assertThat(answer).startsWith("HTTP/1.1 200").doesNotContainIgnoringCase("Access-Control-Allow");
        assertThat(SERVICES.received).isEmpty();
    }

    /** contracts/README.md, "Timeouts" and "Requests at once". */
    @Test
    void theDeadlinesAreTheContracts(@Value("${spring.http.clients.connect-timeout}") Duration connect,
                                     @Value("${spring.http.clients.read-timeout}") Duration read,
                                     @Value("${gateway.exchange-timeout}") Duration exchange,
                                     @Value("${api.max-requests-per-service}") int share) {
        assertThat(List.of(connect, read, exchange))
                .containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(10), Duration.ofSeconds(12));
        assertThat(share).isEqualTo(45);
    }
}
