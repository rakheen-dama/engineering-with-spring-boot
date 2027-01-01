package com.engineeringwithspringboot.showcase.topk.gateway;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The services' API docs, as they are true at the edge. */
class ServiceDocsTest extends EdgeTest {

    @Test
    void areTheServicesOwnWithoutWhatTheGatewayDoesNotRoute() {
        for (var service : Services.ROUTED) {
            SERVICES.reset();
            SERVICES.answer(service, exchange -> Services.json(exchange, 200, """
                    {"openapi":"3.1.0","servers":[{"url":"http://inside:31101"}],
                     "paths":{"/v1/titles/{id}":{"get":{}},"/v1/internal":{"get":{}},"/v3/other":{"get":{}}},
                     "components":{"schemas":{"Café":{}}}}"""));

            var docs = send(request("GET", "/api/docs/" + service).header("Authorization", PASS));

            assertThat(docs.statusCode()).isEqualTo(200);
            assertThat(docs.headers().allValues("Content-Type")).singleElement().asString().startsWith("application/json");
            assertThat(docs.body()).contains("/v1/titles/{id}", "\"openapi\":\"3.1.0\"", "Café", "\"servers\":[{\"url\":\"/\"}]")
                    .doesNotContain("/v3/other", "internal", "inside");
            var forwarded = SERVICES.onlyOne();
            assertThat(forwarded.service()).isEqualTo(service);
            assertThat(forwarded.target()).isEqualTo("/v3/api-docs");
            assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly(token(service));
            assertThat(forwarded.headers().get("Authorization")).as("a pass is for handing in").isNull();
        }
    }

    @Test
    void thatAreSwitchedOffAre404() {
        SERVICES.answer(Services.INGEST, exchange -> Services.json(exchange, 404, "{\"code\":\"not-found\"}"));

        var docs = get("/api/docs/loan-ingest");

        assertThat(docs.statusCode()).isEqualTo(404);
        assertThat(docs.body()).isEqualTo("{\"code\":\"not-found\"}");
    }

    /** It is the service that answered rubbish: not our mistake, and not the caller's. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"application/json | {\"openapi\": | half a document",
            "application/json | [1,2] | no document", "application/json | '' | nothing",
            "text/html | <script>alert(1)</script> | a page", "application/json | <html> | a page that says it isn't one"})
    void thatMakeNoSenseAreTheServicesFault(String contentType, String body, String what) {
        SERVICES.answer(Services.TITLES, exchange -> Services.answer(exchange, 200, contentType, body));

        var docs = get("/api/docs/top-titles");

        assertRefused(docs, 502, "upstream-unavailable");
        assertThat(docs.body()).as(what).contains("\"service\":\"top-titles\"").doesNotContain("<", "openapi");
    }

    /** The rest of an answer that makes no sense is not waited for, and its connection doesn't stay open for good. */
    @Test
    void thatMakeNoSenseAreHungUpOn() throws InterruptedException {
        var hungUp = new CountDownLatch(1);
        SERVICES.answer(Services.TITLES, exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, 0);
            try {
                while (true) {
                    exchange.getResponseBody().write("<p>".repeat(10).getBytes(UTF_8));
                    exchange.getResponseBody().flush();
                    Thread.sleep(50);
                }
            } catch (IOException e) {
                hungUp.countDown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        assertRefused(get("/api/docs/top-titles"), 502, "upstream-unavailable");

        assertThat(hungUp.await(5, TimeUnit.SECONDS)).isTrue();
    }
}
