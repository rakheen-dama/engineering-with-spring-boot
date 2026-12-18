package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.endpoints;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.ServiceTest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class EndpointsTest extends ServiceTest {

    private final String merchant = newMerchant();

    @Test
    void theSecretIsShownOnceAndStoredEncrypted() {
        var created = register(merchant, shopUrl("/once"));
        assertThat(created.propertyNames()).containsExactlyInAnyOrder("id", "object", "url", "createdAt", "secret");
        assertThat(created.path("id").asString()).matches("we_[0-9a-f]{24}");
        assertThat(created.path("object").asString()).isEqualTo("webhook_endpoint");
        var secret = created.path("secret").asString();
        assertThat(secret).matches("whsec_[0-9a-f]{48}");

        for (var path : List.of("/v1/webhook-endpoints", "/dashboard/webhook-endpoints")) {
            var listed = get(merchant, path).path("items");
            assertThat(listed).hasSize(1);
            assertThat(listed.get(0).propertyNames()).containsExactlyInAnyOrder("id", "object", "url", "createdAt");
        }
        var row = jdbc.sql("SELECT endpoints::text FROM endpoints WHERE id = :id").param("id", created.path("id").asString())
                .query(String.class).single();
        var hex = java.util.HexFormat.of().formatHex(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(row).contains(merchant).doesNotContain(secret).doesNotContain(hex);
    }

    @Test
    void aRepeatedUrlIsRefusedUntilItsEndpointIsDeleted() {
        var first = register(merchant, shopUrl("/again"));
        var repeat = call(HttpMethod.POST, merchant, "/dashboard/webhook-endpoints", Map.of("url", shopUrl("/again")));
        assertThat(repeat.getStatusCode().value()).isEqualTo(409);
        assertThat(repeat.getBody().path("code").asString()).isEqualTo("webhook-endpoint-exists");
        assertThat(repeat.getBody().path("endpointId").asString()).isEqualTo(first.path("id").asString());

        assertThat(delete(merchant, first.path("id").asString())).isEqualTo(204);
        assertThat(delete(merchant, first.path("id").asString())).isEqualTo(404);
        assertThat(register(merchant, shopUrl("/again")).path("secret")).isNotEqualTo(first.path("secret"));
        register(newMerchant(), shopUrl("/again"));                    // another merchant's business
    }

    @Test
    void registrationsAtTheSameMomentKeepToTheLimitAndToOnePerUrl() throws Exception {
        assertThat(statuses(20, i -> shopUrl("/limit-" + i))).containsOnly(201, 422)
                .filteredOn(s -> s == 201).hasSize(10);
        assertThat(get(merchant, "/v1/webhook-endpoints").path("items")).hasSize(10);
        assertThat(call(HttpMethod.POST, merchant, "/v1/webhook-endpoints", Map.of("url", shopUrl("/one-more")))
                .getBody().path("code").asString()).isEqualTo("webhook-endpoint-limit");
    }

    @Test
    void theSameUrlAtTheSameMomentIsRegisteredOnce() throws Exception {
        assertThat(statuses(10, i -> shopUrl("/same"))).containsOnly(201, 409).filteredOn(s -> s == 201).hasSize(1);
    }

    @Test
    void anotherMerchantsEndpointIsNotFound() {
        var mine = register(merchant, shopUrl("/private")).path("id").asString();
        var other = newMerchant();
        assertThat(delete(other, mine)).isEqualTo(404);
        assertThat(get(other, "/v1/webhook-endpoints").path("items")).isEmpty();
        assertThat(get(merchant, "/v1/webhook-endpoints").path("items")).hasSize(1);
        assertThat(delete(merchant, "we_nonsense")).isEqualTo(404);
        var notAPath = call(HttpMethod.DELETE, merchant, "/v1/webhook-endpoints/we_%00", null);
        assertThat(notAPath.getStatusCode().value()).isEqualTo(400);       // refused before any of our code
        assertThat(notAPath.getBody().path("code").asString()).isEqualTo("invalid-request");
    }

    @Test
    void urlsThatLeadInsideAreRefusedWithoutSayingWhere() {
        dns.names.put("inside.test", "10.1.2.3");
        for (var url : List.of("http://127.0.0.1/", "http://169.254.169.254/latest/meta-data", "http://[::1]:8080/",
                "http://inside.test/hook", "http://nowhere.test/")) {
            var refused = call(HttpMethod.POST, merchant, "/v1/webhook-endpoints", Map.of("url", url));
            assertThat(refused.getStatusCode().value()).as(url).isEqualTo(422);
            assertThat(refused.getBody().path("code").asString()).as(url).isEqualTo("webhook-url-refused");
            assertThat(refused.getBody().toString()).as(url).doesNotContain("10.1.2.3");
        }
    }

    /** The exemption is the shop's own webhook address, not whatever else runs on its host. */
    @Test
    void anotherPortOfAnAllowedHostIsRefused() {
        for (var url : List.of("http://" + SHOP_HOST + ":31156/actuator/env", "http://" + SHOP_HOST + "/", "https://" + SHOP_HOST + "/")) {
            var refused = call(HttpMethod.POST, merchant, "/v1/webhook-endpoints", Map.of("url", url));
            assertThat(refused.getStatusCode().value()).as(url).isEqualTo(422);
        }
    }

    @Test
    void urlsThatArentWebhookUrlsAreInvalidRequests() {
        for (var url : List.of("", "shop.test/hook", "ftp://shop.test/", "http:///hook", "http://user:pw@shop.test/",
                "http://shop.test/#part", "http://shop.test/a b", "http://shop.test/\u00e9", "http://shop.test:99999/",
                "http://shop.test/" + "x".repeat(2048), "http://shop.test/\0")) {
            assertInvalid(Map.of("url", url), "url");
        }
        assertInvalid(Map.of(), "url");
        assertInvalid(Map.of("url", 7), "url");
        assertInvalid(Map.of("url", shopUrl("/x"), "secret", "mine"), "secret");
        assertThat(call(HttpMethod.GET, null, "/v1/webhook-endpoints", null).getStatusCode().value()).isEqualTo(400);
    }

    private void assertInvalid(Map<String, ?> body, String field) {
        var refused = call(HttpMethod.POST, merchant, "/v1/webhook-endpoints", body);
        assertThat(refused.getStatusCode().value()).as(body.toString()).isEqualTo(400);
        assertThat(refused.getBody().path("code").asString()).isEqualTo("invalid-request");
        assertThat(refused.getBody().path("errors").get(0).path("field").asString()).isEqualTo(field);
    }

    private int delete(String as, String id) {
        return call(HttpMethod.DELETE, as, "/v1/webhook-endpoints/" + id, null).getStatusCode().value();
    }

    private List<Integer> statuses(int requests, IntFunction<String> url) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = new ArrayList<Future<Integer>>();
            for (int i = 0; i < requests; i++) {
                var body = Map.of("url", url.apply(i));
                answers.add(pool.submit(() -> {
                    start.await();
                    return call(HttpMethod.POST, merchant, "/v1/webhook-endpoints", body).getStatusCode().value();
                }));
            }
            start.countDown();
            var statuses = new ArrayList<Integer>();
            for (var answer : answers) {
                statuses.add(answer.get());
            }
            return statuses;
        }
    }
}
