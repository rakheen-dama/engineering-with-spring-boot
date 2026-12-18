package com.engineeringwithspringboot.showcase.paymentsystem.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** J2 looks for a card number in here, so everything must be here. */
class RequestLogTest extends ShopTest {

    @Test
    void everyRequestIsKeptWholeEvenOneNothingReads() {
        var since = Instant.now().minusMillis(1);
        http().send(HttpMethod.POST, "/orders?a=1&b=%20", "{\"card\":\"mine\u0000\"}", "Cookie", "c=1", "Authorization", "Bearer x");
        http().send(HttpMethod.GET, "/nothing/here", null);
        http().send(HttpMethod.GET, "/", null);

        var items = demo("/requests?since=" + since).body().get("items");

        assertThat(items).extracting(i -> i.get("path").asString()).containsExactly("/", "/nothing/here", "/orders?a=1&b=%20");
        var first = items.get(2);
        assertThat(first.get("method").asString()).isEqualTo("POST");
        assertThat(first.get("body").asString()).as("Postgres takes no NUL").isEqualTo("{\"card\":\"mine\uFFFD\"}");
        assertThat(first.get("headers").get("cookie").asString()).isEqualTo("c=1");
        assertThat(first.get("headers").get("authorization").asString()).isEqualTo("Bearer x");
        assertThat(demo("/requests?limit=1").body().get("items")).hasSize(1);
        assertThat(demo("/requests?limit=501").text("code")).isEqualTo("invalid-request");
        assertThat(demo("/requests?since=yesterday").raw()).contains("\"code\":\"invalid-request\"").doesNotContain("yesterday");
    }

    @Test
    void bodiesAreBoundedHoweverTheyAreSent() throws Exception {
        assertThat(http().send(HttpMethod.POST, "/orders", "x".repeat(70_000)).text("code")).isEqualTo("body-too-large");
        var chunked = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/orders"))
                .POST(HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofString("x".repeat(70_000)))).build();
        try (var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            var answer = client.send(chunked, HttpResponse.BodyHandlers.ofString());
            assertThat(answer.statusCode()).isEqualTo(413);
            assertThat(answer.body()).contains("\"code\":\"body-too-large\"");
        }
    }

    @Test
    void theControlsAreTheGatewaysOnly() {
        assertThat(http().send(HttpMethod.GET, "/demo/requests", null).status()).isEqualTo(401);
        assertThat(demo("/charges").status()).as("paymentIntent is required").isEqualTo(400);
    }
}
