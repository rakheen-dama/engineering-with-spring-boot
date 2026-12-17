package com.engineeringwithspringboot.showcase.webhooks.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.webhooks.e2e.Platform.Service;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The main flow and the failures the design is built for, end to end through the gateway's /api, as the UI uses
 * it. Each test uses its own account and demo-merchant hook, so they don't see each other's events.
 */
class WebhooksEndToEndTest {

    static Platform platform;
    static RestClient api;
    static final JsonMapper JSON = JsonMapper.builder().build();

    @BeforeAll
    static void start() {
        platform = new Platform().start();
        api = RestClient.builder().baseUrl(platform.url(Service.GATEWAY))
                .defaultStatusHandler(s -> true, (req, res) -> { }).build();
    }

    @AfterAll
    static void stop() {
        platform.close();
    }

    @Test
    void ordersReachTheMerchantSignedOnceAndInOrder() {
        var endpoint = connect("acct_e1", "e1");

        var order = post("/api/accounts/acct_e1/orders", Map.of("amountCents", 4200));
        var id = order.get("id").asString();
        post("/api/accounts/acct_e1/orders/" + id + "/pay", Map.of());
        post("/api/accounts/acct_e1/orders/" + id + "/ship", Map.of());

        await().atMost(Duration.ofSeconds(30)).until(() -> delivered("acct_e1", endpoint) == 3);
        var verdicts = new ArrayList<String>();
        get("/api/demo-merchant/hooks/e1/requests").forEach(r -> verdicts.add(r.get("verdict").asString()));
        assertThat(verdicts).containsExactlyInAnyOrder("challenge echoed", "applied", "applied", "applied");
        var mirror = get("/api/demo-merchant/accounts/acct_e1/orders/" + id);
        assertThat(mirror.get("status").asString()).isEqualTo("SHIPPED");
        assertThat(mirror.get("version").asInt()).isEqualTo(3);
        var revenue = get("/api/demo-merchant/accounts/acct_e1/revenue");
        assertThat(revenue.get("count").asInt()).isEqualTo(1);
        assertThat(revenue.get("totalCents").asLong()).isEqualTo(4200);

        // The detail tells the whole story: one attempt, HTTP 200, the event as sent.
        var first = get("/api/accounts/acct_e1/deliveries?endpointId=" + endpoint).get("items").get(0);
        var detail = get("/api/accounts/acct_e1/deliveries/" + first.get("id").asLong());
        assertThat(detail.get("timeline").get(0).get("result").get("statusCode").asInt()).isEqualTo(200);
        assertThat(detail.get("payload").asString()).contains(id);
    }

    @Test
    void anotherTenantSeesNothing() {
        connect("acct_e5", "e5");
        var other = connect("acct_e6", "e6");
        post("/api/accounts/acct_e5/orders", Map.of("amountCents", 1));

        await().atMost(Duration.ofSeconds(20)).until(() -> delivered("acct_e5", null) == 1);
        assertThat(get("/api/accounts/acct_e6/deliveries?endpointId=" + other).get("items")).isEmpty();
        assertThat(get("/api/demo-merchant/hooks/e6/requests")).hasSize(1);     // the challenge only
    }

    @Test
    void anInternalAddressIsRefusedAtRegistration() {
        var refused = api.post().uri("/api/accounts/acct_e2/endpoints").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("url", "http://169.254.169.254/latest/meta-data", "eventTypes", List.of("order.created")))
                .retrieve().toEntity(String.class);

        assertThat(refused.getStatusCode().value()).isEqualTo(422);
        assertThat(refused.getHeaders().getContentType().toString()).isEqualTo("application/problem+json");
        assertThat(JSON.readTree(refused.getBody()).get("detail").asString()).contains("internal address");
    }

    @Test
    void deliveriesContinueWhileTheControlPlaneIsDown() {
        var endpoint = connect("acct_e3", "e3");
        platform.stop(Service.SUBSCRIPTIONS);
        try {
            var down = api.get().uri("/api/accounts/acct_e3/endpoints").retrieve().toEntity(String.class);
            assertThat(down.getStatusCode().value()).isEqualTo(502);
            assertThat(JSON.readTree(down.getBody()).get("detail").asString())
                    .isEqualTo("subscription-service unavailable");

            for (int i = 0; i < 5; i++) {
                post("/api/accounts/acct_e3/orders", Map.of("amountCents", 100 + i));
            }
            await().atMost(Duration.ofSeconds(20)).until(() -> delivered("acct_e3", endpoint) == 5);
        } finally {
            platform.start(Service.SUBSCRIPTIONS);
        }
        var back = api.get().uri("/api/accounts/acct_e3/endpoints").retrieve().toEntity(String.class);
        assertThat(back.getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void aFailingMerchantOpensTheCircuitThenItsDeadLetterIsReplayedAndBookedOnce() {
        var endpoint = connect("acct_e4", "e4");
        behave("e4", List.of(Map.of("type", "order.paid", "action", "fail", "status", 500)));
        var order = post("/api/accounts/acct_e4/orders", Map.of("amountCents", 2500)).get("id").asString();
        post("/api/accounts/acct_e4/orders/" + order + "/pay", Map.of());

        var sawOpen = new AtomicBoolean();
        await().atMost(Duration.ofSeconds(60)).until(() -> {
            for (var h : get("/api/accounts/acct_e4/endpoint-health")) {
                if (h.get("state").asString().equals("OPEN")) {
                    sawOpen.set(true);
                }
            }
            return status("acct_e4", endpoint, "order.paid").equals("DEAD");
        });
        assertThat(sawOpen).as("the circuit opened on the way").isTrue();
        var dead = get("/api/accounts/acct_e4/deliveries?status=DEAD").get("items").get(0);
        assertThat(dead.get("attempts").asInt()).isEqualTo(8);
        assertThat(dead.get("lastOutcome").asString()).isEqualTo("HTTP 500");

        behave("e4", List.of());
        var replay = api.post().uri("/api/accounts/acct_e4/deliveries/" + dead.get("id").asLong() + "/replay")
                .retrieve().toEntity(String.class);
        assertThat(replay.getStatusCode().value()).isEqualTo(202);
        await().atMost(Duration.ofSeconds(30)).until(() -> status("acct_e4", endpoint, "order.paid").equals("DELIVERED"));
        assertThat(get("/api/demo-merchant/accounts/acct_e4/revenue").get("count").asInt()).isEqualTo(1);
    }

    @Test
    void aRotatedSecretKeepsTheOldOneSigningUntilTheMerchantSwitches() {
        var endpoint = connect("acct_e7", "e7");
        var rotation = post("/api/accounts/acct_e7/endpoints/" + endpoint + "/rotate-secret", Map.of());
        assertThat(rotation.get("previousExpiresAt").isNull()).isFalse();
        await().atMost(Duration.ofSeconds(10)).until(() -> replicaVersion("acct_e7", endpoint) == 2);

        post("/api/accounts/acct_e7/orders", Map.of("amountCents", 7));
        await().atMost(Duration.ofSeconds(20)).until(() -> delivered("acct_e7", endpoint) == 1);
        var received = get("/api/demo-merchant/hooks/e7/requests").get(0);
        assertThat(received.get("verdict").asString()).isEqualTo("applied");
        assertThat(received.get("headers").get("webhook-signature").asString().split(" ")).hasSize(2);
    }

    /**
     * Review of #63: an event the database refuses (a NUL character in its order id) was retried in place forever,
     * and every event behind it on its partition waited. It goes to the dead-letter topic instead, and the next
     * event on the same partition is delivered.
     */
    @Test
    void anEventTheDatabaseRefusesIsDeadLetteredAndItsPartitionMovesOn() throws Exception {
        var endpoint = connect("acct_e8", "e8");
        var key = "dlt-" + UUID.randomUUID();      // one key: both records land on the same partition, in order
        var bad = "{\"id\":\"evt_bad_" + key + "\",\"type\":\"order.created\",\"accountId\":\"acct_e8\","
                + "\"data\":{\"orderId\":\"\\u0000\"}}";
        var goodId = "evt_good_" + key;
        var good = "{\"id\":\"" + goodId + "\",\"type\":\"order.created\",\"accountId\":\"acct_e8\","
                + "\"data\":{\"orderId\":\"" + UUID.randomUUID() + "\"}}";
        var props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, platform.kafkaBootstrapServers());
        try (var producer = new KafkaProducer<>(props, new StringSerializer(), new StringSerializer())) {
            producer.send(new ProducerRecord<>("orders.events", key, bad)).get();
            producer.send(new ProducerRecord<>("orders.events", key, good)).get();
        }

        await().atMost(Duration.ofSeconds(30)).until(() -> {
            for (var d : get("/api/accounts/acct_e8/deliveries?endpointId=" + endpoint).get("items")) {
                if (d.get("eventId").asString().equals(goodId)) {
                    return true;
                }
            }
            return false;
        });
        var consumerProps = new Properties();
        consumerProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, platform.kafkaBootstrapServers());
        consumerProps.put(ConsumerConfig.GROUP_ID_CONFIG, "e2e-" + UUID.randomUUID());
        consumerProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (var consumer = new KafkaConsumer<>(consumerProps, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of("orders.events.dlt"));
            var found = new AtomicBoolean();
            await().atMost(Duration.ofSeconds(20)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).forEach(r -> found.compareAndSet(false, key.equals(r.key())));
                return found.get();
            });
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────

    /** "Connect demo merchant": register the hook's URL, install the secret, wait until delivery-service has it. */
    private static String connect(String account, String hook) {
        var base = get("/api/demo-merchant/info").get("hookBaseUrl").asString();
        var registration = post("/api/accounts/" + account + "/endpoints",
                Map.of("url", base + "/" + hook, "eventTypes", List.of("order.created", "order.paid", "order.shipped")));
        assertThat(registration.get("endpoint").get("status").asString()).isEqualTo("ACTIVE");
        post("/api/demo-merchant/hooks/" + hook + "/secrets", Map.of("secret", registration.get("secret").asString()));
        var id = registration.get("endpoint").get("id").asString();
        await().atMost(Duration.ofSeconds(10)).until(() -> replicaVersion(account, id) == 1);
        return id;
    }

    private static void behave(String hook, List<Map<String, Object>> rules) {
        var r = api.put().uri("/api/demo-merchant/hooks/" + hook + "/behaviour").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("rules", rules, "refuseChallenge", false)).retrieve().toEntity(String.class);
        assertThat(r.getStatusCode().is2xxSuccessful()).as(r.getBody()).isTrue();
    }

    private static long replicaVersion(String account, String endpoint) {
        for (var h : get("/api/accounts/" + account + "/endpoint-health")) {
            if (h.get("endpointId").asString().equals(endpoint)) {
                return h.get("replicaVersion").asLong();
            }
        }
        return 0;
    }

    private static int delivered(String account, String endpoint) {
        var q = endpoint == null ? "" : "&endpointId=" + endpoint;
        return get("/api/accounts/" + account + "/deliveries?status=DELIVERED" + q).get("items").size();
    }

    private static String status(String account, String endpoint, String type) {
        var items = get("/api/accounts/" + account + "/deliveries?eventType=" + type + "&endpointId=" + endpoint)
                .get("items");
        return items.isEmpty() ? "NONE" : items.get(0).get("status").asString();
    }

    private static JsonNode get(String path) {
        return parse(api.get().uri(path).retrieve().toEntity(String.class));
    }

    private static JsonNode post(String path, Object body) {
        return parse(api.post().uri(path).contentType(MediaType.APPLICATION_JSON).body(body).retrieve()
                .toEntity(String.class));
    }

    private static JsonNode parse(ResponseEntity<String> response) {
        assertThat(response.getStatusCode().is2xxSuccessful()).as(response.getBody()).isTrue();
        return JSON.readTree(response.getBody());
    }
}
