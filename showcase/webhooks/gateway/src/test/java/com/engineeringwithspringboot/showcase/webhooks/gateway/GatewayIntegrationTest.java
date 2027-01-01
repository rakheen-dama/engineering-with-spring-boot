package com.engineeringwithspringboot.showcase.webhooks.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * The edge on its own, with every service unreachable (port 9 on loopback: nothing listens): a route whose service
 * is down answers a ProblemDetail naming it, every API response carries X-Trace-Id, the UI comes from the jar, and
 * the actuator is not on the public port.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=gateway", "management.server.port=0", "management.tracing.export.enabled=false",
        "LOG_FORMAT=", "ORDERS_URL=http://127.0.0.1:9", "SUBSCRIPTIONS_URL=http://127.0.0.1:9",
        "DELIVERY_URL=http://127.0.0.1:9", "DEMO_MERCHANT_URL="})
class GatewayIntegrationTest {

    @LocalServerPort
    int port;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://127.0.0.1:" + port)
                .defaultStatusHandler(s -> true, (req, res) -> { }).build();
    }

    @Test
    void anUnreachableServiceIsA502ProblemDetailNamingIt() {
        var response = client().get().uri("/api/accounts/acct_demo/endpoints").retrieve().toEntity(String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(502);
        assertThat(response.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(response.getBody()).contains("\"detail\":\"subscription-service unavailable\"");
        assertThat(response.getHeaders().getFirst("X-Trace-Id")).matches("[0-9a-f]{32}");
    }

    @Test
    void servesTheUiAndKeepsTheActuatorOffThePublicPort() {
        var index = client().get().uri("/").retrieve().toEntity(String.class);
        assertThat(index.getStatusCode().value()).isEqualTo(200);
        assertThat(index.getBody()).contains("<div id=\"root\">");

        assertThat(client().get().uri("/actuator/prometheus").retrieve().toEntity(String.class).getStatusCode().value())
                .isEqualTo(404);
        assertThat(client().get().uri("/api/accounts/acct_demo/internal").retrieve().toEntity(String.class)
                .getStatusCode().value()).isEqualTo(404);
    }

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
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void withoutADemoMerchantThereIsNoDemoRoute() {
        assertThat(client().get().uri("/api/meta").retrieve().body(String.class)).contains("\"demoMerchant\":false");
        assertThat(client().get().uri("/api/demo-merchant/info").retrieve().toEntity(String.class)
                .getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void namesTheServiceBehindEachPath() {
        assertThat(UpstreamErrors.service("/api/accounts/a/orders/x/pay")).isEqualTo("orders-service");
        assertThat(UpstreamErrors.service("/api/accounts/a/endpoint-health")).isEqualTo("delivery-service");
        assertThat(UpstreamErrors.service("/api/accounts/a/deliveries/1/replay")).isEqualTo("delivery-service");
        assertThat(UpstreamErrors.service("/api/demo-merchant/hooks/shop")).isEqualTo("merchant-app");
    }

    /** QA 2026-12-17 E5: Tomcat refuses an encoded slash before Spring; it answered with an HTML page. */
    @Test
    void aPathTomcatRefusesIsStillAProblemDetail() throws Exception {
        var http = HttpClient.newHttpClient();
        for (var path : new String[] {"/api/accounts/acct_x%2F..%2Facct_y/endpoints", "/api/demo-merchant/hooks/a%2Fb"}) {
            var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(400);
            assertThat(response.headers().firstValue("content-type")).hasValueSatisfying(
                    type -> assertThat(type).startsWith("application/problem+json"));
            assertThat(response.body()).contains("\"status\":400").doesNotContain("<html");
        }
    }

    /**
     * QA 2026-12-17 K5: request headers over Tomcat's limit were answered 400 with a detail about encoded slashes. They
     * are a 431 ProblemDetail that says what was too large.
     */
    @Test
    void headersOverTheLimitAreA431ProblemDetail() throws Exception {
        var response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/api/meta")).header("X-Big", "x".repeat(12_000)).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(431);
        assertThat(response.headers().firstValue("content-type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.body()).contains("\"status\":431").contains("headers").doesNotContain("slash");
    }

    /** QA 2026-12-17 E6: a 5 MB body was accepted; the edge refuses anything over api.max-body-size. */
    @Test
    void aBodyOverTheLimitIsA413ProblemDetailBeforeAnyServiceIsCalled() {
        var response = client().post().uri("/api/accounts/acct_demo/orders").contentType(MediaType.APPLICATION_JSON)
                .body("{\"amountCents\":1,\"pad\":\"" + "x".repeat(70 * 1024) + "\"}")
                .retrieve().toEntity(String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(response.getHeaders().getFirst("X-Trace-Id")).matches("[0-9a-f]{32}");
    }
}
