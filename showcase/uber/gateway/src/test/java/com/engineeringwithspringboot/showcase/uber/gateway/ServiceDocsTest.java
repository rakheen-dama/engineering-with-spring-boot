package com.engineeringwithspringboot.showcase.uber.gateway;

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
                     "paths":{"/api/rides":{"get":{}},"/v3/other":{"get":{}}},
                     "components":{"schemas":{"Café":{}}}}"""));

            var docs = send(request("GET", "/api/docs/" + service, ADA).header("X-User-Id", BEN));

            assertThat(docs.statusCode()).isEqualTo(200);
            assertThat(docs.headers().allValues("Content-Type")).singleElement().asString().startsWith("application/json");
            assertThat(docs.body()).contains("/api/rides", "\"openapi\":\"3.1.0\"", "Café", "\"servers\":[{\"url\":\"/\"}]")
                    .doesNotContain("/v3/other", "inside");
            var forwarded = SERVICES.onlyOne();
            assertThat(forwarded.service()).isEqualTo(service);
            assertThat(forwarded.target()).isEqualTo("/v3/api-docs");
            assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly(service.equals("city") ? "token-of-city-for-tests" : "token-of-" + service);
            assertThat(forwarded.headers().get("X-User-Id")).as("docs are about nobody").isNull();
            assertThat(forwarded.headers().get("X-Acting-As")).isNull();
        }
    }

    @Test
    void thatAreSwitchedOffAre404() {
        SERVICES.answer(Services.RIDE, exchange -> Services.json(exchange, 404, "{\"code\":\"not-found\"}"));

        var docs = get("/api/docs/ride-service", null);

        assertThat(docs.statusCode()).isEqualTo(404);
        assertThat(docs.body()).isEqualTo("{\"code\":\"not-found\"}");
    }

    /** It is the service that answered rubbish: not our mistake, and not the caller's. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"application/json | {\"openapi\": | half a document",
            "application/json | [1,2] | no document", "application/json | '' | nothing",
            "text/html | <script>alert(1)</script> | a page", "application/json | <html> | a page that says it isn't one"})
    void thatMakeNoSenseAreTheServicesFault(String contentType, String body, String what) {
        SERVICES.answer(Services.LOCATION, exchange -> Services.answer(exchange, 200, contentType, body));

        var docs = get("/api/docs/location-service", null);

        assertRefused(docs, 502, "upstream-unavailable");
        assertThat(docs.body()).as(what).contains("\"service\":\"location-service\"").doesNotContain("<", "openapi");
    }

    /** The rest of an answer that makes no sense is not waited for, and its connection doesn't stay open for good. */
    @Test
    void thatMakeNoSenseAreHungUpOn() throws InterruptedException {
        var hungUp = new CountDownLatch(1);
        SERVICES.answer(Services.LOCATION, exchange -> {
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

        assertRefused(get("/api/docs/location-service", null), 502, "upstream-unavailable");

        assertThat(hungUp.await(5, TimeUnit.SECONDS)).isTrue();
    }
}
