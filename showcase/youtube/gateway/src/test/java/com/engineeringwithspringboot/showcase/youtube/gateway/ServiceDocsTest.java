package com.engineeringwithspringboot.showcase.youtube.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The services' API docs, as they are true at the edge. */
class ServiceDocsTest extends EdgeTest {

    @Test
    void areTheServicesOwnWithoutWhatTheGatewayDoesNotRoute() {
        for (var service : Services.NAMES) {
            SERVICES.reset();
            SERVICES.answer(service, exchange -> Services.json(exchange, 200, """
                    {"openapi":"3.1.0","servers":[{"url":"http://inside:31101"}],
                     "paths":{"/api/shelf":{"get":{}},"/storage-events":{"post":{}},"/internal/clips/waiting":{"get":{}}},
                     "components":{"schemas":{"Café":{}}}}"""));

            var docs = send(request("GET", "/api/docs/" + service, MARA).header("X-User-Id", INES));

            assertThat(docs.statusCode()).isEqualTo(200);
            assertThat(docs.headers().allValues("Content-Type")).singleElement().asString().startsWith("application/json");
            assertThat(docs.body()).contains("/api/shelf", "\"openapi\":\"3.1.0\"", "Café", "\"servers\":[{\"url\":\"/\"}]")
                    .doesNotContain("/internal", "/storage-events", "inside");
            var forwarded = SERVICES.onlyOne();
            assertThat(forwarded.service()).isEqualTo(service);
            assertThat(forwarded.target()).isEqualTo("/v3/api-docs");
            assertThat(forwarded.headers().get("X-Caller-Token")).containsExactly("token-" + service);
            assertThat(forwarded.headers().get("X-User-Id")).as("docs are about nobody").isNull();
            assertThat(forwarded.headers().get("X-Acting-As")).isNull();
        }
    }

    @Test
    void thatAreSwitchedOffAre404() {
        SERVICES.answer(Services.VIDEO, exchange -> Services.json(exchange, 404, "{\"code\":\"not-found\"}"));

        var docs = get("/api/docs/video-service", null);

        assertThat(docs.statusCode()).isEqualTo(404);
        assertThat(docs.body()).isEqualTo("{\"code\":\"not-found\"}");
    }

    /** It is the service that answered rubbish: not our mistake, and not the caller's. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"application/json | {\"openapi\": | half a document",
            "application/json | [1,2] | no document", "application/json | '' | nothing",
            "text/html | <script>alert(1)</script> | a page", "application/json | <html> | a page that says it isn't one"})
    void thatMakeNoSenseAreTheServicesFault(String contentType, String body, String what) {
        SERVICES.answer(Services.PROCESSING, exchange -> Services.answer(exchange, 200, contentType, body));

        var docs = get("/api/docs/processing-service", null);

        assertRefused(docs, 502, "upstream-unavailable");
        assertThat(docs.body()).as(what).contains("\"service\":\"processing-service\"").doesNotContain("<", "openapi");
    }
}
