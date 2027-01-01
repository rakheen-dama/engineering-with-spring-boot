package com.engineeringwithspringboot.showcase.contention.app.web;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.contention.app.FrontrowTest;
import com.engineeringwithspringboot.showcase.contention.app.events.Events;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The API from outside: what it refuses, and how it says so. */
@FrontrowTest
class ApiTest {

    record Answer(int status, HttpResponse<String> http, JsonNode json) {
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @LocalServerPort
    int port;
    @Autowired
    JsonMapper mapper;
    @Autowired
    Events events;

    /**
     * In the image every file has the same date, whatever the build: a browser that is told "not modified" by it keeps the page of
     * the build before, even after a reload. What is in the file decides.
     */
    @Test
    void aFileFromAnotherBuildIsNotTakenForThisOne() throws Exception {
        var page = file("/");
        assertThat(page.headers().firstValue("Cache-Control")).hasValue("no-cache");
        var script = Pattern.compile("/assets/[^\"]+\\.js").matcher(page.body()).results().findFirst().orElseThrow().group();
        assertThat(file(script).headers().firstValue("Cache-Control")).hasValue("max-age=31536000, public, immutable");

        for (var file : List.of("/", "/favicon.svg", script)) {
            var now = file(file);
            assertThat(now.headers().firstValue("Last-Modified")).as(file).isEmpty();
            var byDate = file(file, "If-Modified-Since", "Fri, 01 Jan 2100 00:00:00 GMT");
            assertThat(byDate.statusCode()).as(file + ", kept with a date").isEqualTo(200);
            assertThat(byDate.body()).as(file).isEqualTo(now.body());
        }
        for (var file : List.of("/", "/favicon.svg")) {
            var tag = file(file).headers().firstValue("ETag").orElse("none");
            assertThat(file(file, "If-None-Match", tag).statusCode()).as(file + ", kept from this build").isEqualTo(304);
            assertThat(file(file, "If-None-Match", "\"another-build\"").statusCode()).as(file + ", kept from another").isEqualTo(200);
        }
        assertThat(file("/assets/old-file.js").statusCode()).isEqualTo(404);
    }

    private HttpResponse<String> file(String path, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void holdPayAndLook() throws Exception {
        var event = post("/api/events", """
                {"name": "api", "rows": 2, "seatsPerRow": 3, "standing": 5}""");
        assertThat(event.status).isEqualTo(201);
        var path = "/api/events/" + event.json.get("id").asLong();

        var held = post(path + "/holds", """
                {"buyer": "alice", "seats": ["B2"], "standing": 1}""");
        assertThat(held.status).isEqualTo(201);
        assertThat(held.http.headers().firstValue("X-Trace-Id")).isPresent();
        assertThat(held.json.get("facts").findValuesAsString("text")).contains("conditional write: 1 row changed");
        assertThat(state(get(path + "?buyer=alice").json, "B2")).isEqualTo("held-by-you");
        var bobs = get(path + "?buyer=bob");
        assertThat(state(bobs.json, "B2")).isEqualTo("held");
        assertThat(bobs.http.body()).as("who holds a seat is nobody else's business").doesNotContain("alice");

        var taken = post(path + "/holds", """
                {"buyer": "bob", "seats": ["B2"]}""");
        assertThat(taken.status).isEqualTo(409);
        assertThat(taken.http.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(taken.json.get("code").asString()).isEqualTo("seat-taken");
        assertThat(taken.json.at("/seats/0").asString()).isEqualTo("B2");
        assertThat(taken.json.at("/facts/0/text").asString()).isEqualTo("conditional write: 0 rows changed; B2 is held");

        var order = "/api/orders/" + held.json.at("/order/id").asString();
        assertThat(get(order + "?buyer=bob").json.get("code").asString()).isEqualTo("not-yours");
        assertThat(post(order + "/pay", """
                {"buyer": "alice"}""").json.at("/order/tickets")).hasSize(2);
        assertThat(state(get(path).json, "B2")).isEqualTo("sold");
        assertThat(get(path + "/stats?buyer=alice").json.at("/buyer/paid").asInt()).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"name":"x","rows":0}                              | rows        | an event needs at least one row of seats or a standing tier
            {"name":"x","rows":51,"seatsPerRow":1}             | rows        | must be less than or equal to 50
            {"name":"x","rows":1}                              | seatsPerRow | must be at least 1 when there are rows
            {"name":"x","rows":1.5,"seatsPerRow":1}            | rows        | must be a whole number
            {"name":"x","standing":"12"}                       | standing    | must be a whole number
            {"name":" ","standing":1}                          | name        | must not be blank
            {"name":5,"standing":1}                            | name        | must be a string
            {"name":"a\\u0000b","standing":1}                  | name        | must not contain a NUL character
            """)
    void refusesEventsThatMakeNoSense(String body, String field, String message) throws Exception {
        int before = events.list(200).size();
        var answer = post("/api/events", body);

        assertThat(answer.status).isEqualTo(400);
        assertThat(answer.json.at("/errors/0/field").asString()).isEqualTo(field);
        assertThat(answer.json.at("/errors/0/message").asString()).isEqualTo(message);
        assertThat(events.list(200)).hasSize(before);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"buyer":"alice"}                                          | seats
            {"buyer":"alice","seats":["A1","A1"]}                      | seats
            {"buyer":"alice","seats":["Z9"]}                           | seats
            {"buyer":"alice","seats":["a1"]}                           | seats[0]
            {"buyer":"alice","seats":["A1","A2","A3","A4","A5"]}       | seats
            {"buyer":"alice","seats":["A1"],"bestAvailable":2}         | bestAvailable
            {"buyer":"alice","standing":5}                             | standing
            {"buyer":"alice","standing":1}                             | standing
            {"buyer":"Robert'); DROP TABLE","seats":["A1"]}            | buyer
            {"seats":["A1"]}                                           | buyer
            """)
    void refusesHoldsThatMakeNoSense(String body, String field) throws Exception {
        long event = events.create("seats only", 1, 6, 0).id();
        var answer = post("/api/events/" + event + "/holds", body);

        assertThat(answer.status).as(answer.http.body()).isEqualTo(400);
        assertThat(answer.json.at("/errors/0/field").asString()).isEqualTo(field);
    }

    @Test
    void answersWhatItDoesNotHaveWithA404() throws Exception {
        assertThat(get("/api/events/999999999").status).isEqualTo(404);
        assertThat(post("/api/events/999999999/holds", "{\"buyer\":\"alice\",\"standing\":1}").status).isEqualTo(404);
        assertThat(get("/api/demo-crowd/runs/01a286e1-5406-7b5d-b9a2-35f9c181dcbc").status)
                .as("no demo crowd is configured").isEqualTo(404);
        assertThat(get("/actuator/health").status).as("the actuator is on its own port").isEqualTo(404);
    }

    /** QA 2026-12-18 M2: the newest 50 orders of any status, filtered afterwards, lost older paid ones. */
    @Test
    void paidOrdersAreFoundBehindLaterOnesAndAllOfThemCanBeReached() throws Exception {
        var paid = new java.util.ArrayList<String>();
        for (int e = 0; e < 2; e++) {
            long event = events.create("history " + e, 0, 0, 100).id();
            for (int i = 0; i < 3; i++) {
                paid.addFirst(hold(event));
                post("/api/orders/" + paid.getFirst() + "/pay", "{\"buyer\":\"historian\"}");
            }
            for (int i = 0; i < 30; i++) {
                post("/api/orders/" + hold(event) + "/release", "{\"buyer\":\"historian\"}");
            }
        }

        assertThat(get("/api/orders?buyer=historian&status=paid").json.findValuesAsString("status"))
                .hasSize(6).containsOnly("paid");
        var seen = new java.util.ArrayList<String>();
        var page = get("/api/orders?buyer=historian&status=paid&limit=4").json;
        while (!page.isEmpty()) {
            page.forEach(order -> seen.add(order.get("id").asString()));
            page = get("/api/orders?buyer=historian&status=paid&limit=4&before=" + seen.getLast()).json;
        }
        assertThat(seen).isEqualTo(paid);
    }

    private String hold(long event) throws Exception {
        return post("/api/events/" + event + "/holds", "{\"buyer\":\"historian\",\"standing\":1}")
                .json.at("/order/id").asString();
    }

    @Test
    void askingForTooManyAtOnceSaysSo() throws Exception {
        long event = events.create("six", 1, 6, 6).id();
        var answer = post("/api/events/" + event + "/holds",
                "{\"buyer\":\"erin\",\"seats\":[\"A1\",\"A2\",\"A3\",\"A4\"],\"standing\":2}");
        assertThat(answer.status).isEqualTo(422);
        assertThat(answer.json.get("detail").asString())
                .isEqualTo("You asked for 6 tickets; the most is 4 per customer for this event");
    }

    @Test
    void boundsTheBody() throws Exception {
        assertThat(post("/api/events", "{\"name\":\"" + "x".repeat(70_000) + "\"}").status).isEqualTo(413);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/events/../orders", "/api/events/%2e%2e/orders", "/api/events;x=1", "/api/./events",
            "/api/events/a%2Fb"})
    void refusesPathsThatAreNotPlain(String path) throws IOException {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n").getBytes(UTF_8));
            var answer = new String(socket.getInputStream().readAllBytes(), UTF_8);
            assertThat(answer).startsWith("HTTP/1.1 400").containsIgnoringCase("content-type: application/problem+json");
        }
    }

    private static String state(JsonNode page, String label) {
        for (var seat : page.get("seats")) {
            if (seat.get("label").asString().equals(label)) {
                return seat.get("state").asString();
            }
        }
        throw new AssertionError("no seat " + label);
    }

    private Answer get(String path) throws Exception {
        return send(HttpRequest.newBuilder(uri(path)).GET());
    }

    private Answer post(String path, String body) throws Exception {
        return send(HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private Answer send(HttpRequest.Builder request) throws Exception {
        var http = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Answer(http.statusCode(), http, http.body().isEmpty() ? null : mapper.readTree(http.body()));
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
