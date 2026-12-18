package com.engineeringwithspringboot.showcase.paymentsystem.webhooks.deliveries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.paymentsystem.webhooks.ServiceTest;
import io.opentelemetry.api.trace.StatusCode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/** The queue and its workers, against Postgres and shops that answer, fail, or say nothing. */
class DeliveriesTest extends ServiceTest {

    @Autowired
    Deliveries deliveries;
    @Autowired
    Attempts attempts;
    @Autowired
    Retention retention;

    private final String merchant = newMerchant();

    /** Nothing a test left waiting is sent during the next one. */
    @AfterEach
    void endWhatIsLeft() {
        workers.stop();
        jdbc.sql("UPDATE deliveries SET status = 'failed', finished_at = now(), lease_until = NULL WHERE status = 'pending'")
                .update();
        workers.start();
    }

    @Test
    void twoInstancesNeverClaimTheSameDelivery() throws Exception {
        workers.stop();
        var ids = new ArrayList<Long>();
        for (int e = 0; e < 70; e++) {
            var endpoint = insertEndpoint("/race-" + e);
            for (int d = 0; d < 3; d++) {
                ids.add(deliveryFor(merchant, endpoint, null));
            }
        }
        var claimed = new ConcurrentLinkedQueue<Long>();
        atOnce(4, () -> {
            for (var batch = deliveries.claim(10); !batch.isEmpty(); batch = deliveries.claim(10)) {
                batch.forEach(c -> claimed.add(c.id()));
            }
            return null;
        });
        // A claimer that finds only rows another one holds stops early; what is left is picked up by the next poll.
        for (var batch = deliveries.claim(500); !batch.isEmpty(); batch = deliveries.claim(500)) {
            batch.forEach(c -> claimed.add(c.id()));
        }

        assertThat(claimed).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(jdbc.sql("SELECT DISTINCT attempts FROM deliveries WHERE merchant_id = :m").param("m", merchant)
                .query(Integer.class).list()).containsExactly(1);
    }

    @Test
    void aWorkerThatDiesAfterTheShops200LeavesTheDeliveryToAnother() {
        workers.stop();
        var id = deliveryFor(merchant, register(merchant, shopUrl("/died")).path("id").asString(), null);
        var claimed = claim(id);
        assertThat(attempts.send(claimed).statusCode()).isEqualTo(200);
        // ... and the process is gone: nothing was recorded.
        workers.start();

        awaitStatus(id, "delivered");
        assertThat(SHOP.received("/died")).hasSize(2);
        assertThat(SHOP.received("/died")).extracting(r -> r.eventId()).containsOnly(claimed.eventId());
        var log = get(merchant, "/dashboard/webhook-deliveries/" + id).path("attemptLog");
        assertThat(log).hasSize(2);
        assertThat(log.get(0).path("error").asString()).isEqualTo(Deliveries.NO_RESULT);
        assertThat(log.get(0).path("statusCode").isNull()).isTrue();
        assertThat(log.get(1).path("statusCode").asInt()).isEqualTo(200);
    }

    @Test
    void aSenderThatLostItsLeaseChangesNothingButItsOwnLine() {
        workers.stop();
        var id = deliveryFor(merchant, insertEndpoint("/late"), null);
        var late = claim(id);
        expireLease(id);
        deliveries.releaseExpired();
        var current = claim(id);
        assertThat(current.attempt()).isEqualTo(2);

        deliveries.record(late, new Outcome(Instant.now(), 7, 503, null));

        var row = jdbc.sql("SELECT attempts, lease_until IS NOT NULL AS held FROM deliveries WHERE id = :id")
                .param("id", id).query().singleRow();
        assertThat(row).containsEntry("attempts", 2).containsEntry("held", true);
        assertThat(jdbc.sql("SELECT status_code FROM delivery_attempts WHERE delivery_id = :id").param("id", id)
                .query(Integer.class).list()).containsExactly(503);
        deliveries.record(current, new Outcome(Instant.now(), 5, 200, null));
        assertThat(status(id)).isEqualTo("delivered");
    }

    @Test
    void aLastAttemptThatRecordedNothingEndsTheDelivery() {
        workers.stop();
        var id = deliveryFor(merchant, insertEndpoint("/last"), null);
        jdbc.sql("UPDATE deliveries SET attempts = 2 WHERE id = :id").param("id", id).update();
        assertThat(claim(id).attempt()).isEqualTo(3);
        expireLease(id);
        workers.start();

        awaitStatus(id, "failed");
        assertThat(SHOP.received("/last")).isEmpty();
        assertThat(get(merchant, "/dashboard/webhook-deliveries/" + id).path("facts").get(0).path("text").asString())
                .isEqualTo("attempt 3 of 3 failed: " + Deliveries.NO_RESULT + "; no more tries");
    }

    @Test
    void aSlowShopGetsAFewAtATimeAndHoldsUpNobody() {
        var answer = SHOP.hold("/slow");
        var slow = insertEndpoint("/slow");
        for (int i = 0; i < 100; i++) {
            deliveryFor(merchant, slow, null);
        }
        await().atMost(Duration.ofSeconds(5)).until(() -> SHOP.received("/slow").size() >= 3);
        var quick = deliveryFor(merchant, insertEndpoint("/quick"), null);

        awaitStatus(quick, "delivered");
        assertThat(jdbc.sql("SELECT count(*) FROM deliveries WHERE endpoint_id = :e AND lease_until IS NOT NULL")
                .param("e", slow).query(Integer.class).single()).isLessThanOrEqualTo(3);
        assertThat(SHOP.mostAtOnce("/slow")).isLessThanOrEqualTo(6);   // ours gave up on three; the shop still holds them
        answer.countDown();
    }

    @Test
    void aShutdownLetsTheAttemptUnderWayFinishAndRecordsIt() {
        var answer = SHOP.hold("/shutdown");
        var id = deliveryFor(merchant, insertEndpoint("/shutdown"), null);
        await().atMost(Duration.ofSeconds(5)).until(() -> SHOP.received("/shutdown").size() == 1);
        Thread.ofVirtual().start(() -> {
            await().until(() -> !workers.isRunning());       // the shop answers once the shutdown has begun
            answer.countDown();
        });

        workers.stop();

        assertThat(status(id)).isEqualTo("delivered");
        assertThat(SHOP.received("/shutdown")).hasSize(1);
    }

    @Test
    void retriesUntilDeliveredAndSignsEachAttemptAnew() {
        SHOP.answers("/flaky", 503, 302, 204);
        var id = deliveryFor(merchant, register(merchant, shopUrl("/flaky")).path("id").asString(), null);

        awaitStatus(id, "delivered");
        var delivery = get(merchant, "/dashboard/webhook-deliveries/" + id);
        assertThat(delivery.path("attemptLog").values()).extracting(a -> a.path("statusCode").asInt())
                .containsExactly(503, 302, 204);
        assertThat(delivery.path("deliveredAt").isNull()).isFalse();
        assertThat(delivery.path("nextAttemptAt").isNull()).isTrue();
        assertThat(delivery.path("lastError").isNull()).isTrue();
        assertThat(delivery.path("facts")).isEmpty();
        assertThat(SHOP.received("/flaky")).extracting(r -> r.eventId())
                .containsOnly(delivery.path("eventId").asString());
    }

    @Test
    void givesUpAfterTheLastTryAndSaysSo() {
        SHOP.answers("/broken", 500);
        var id = deliveryFor(merchant, insertEndpoint("/broken"), null);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(facts(id))
                .matches("attempt 1 of 3 failed: 500; next at \\d\\d:\\d\\d:\\d\\d|attempt 2 of 3 failed: 500; .*"));
        awaitStatus(id, "failed");
        assertThat(facts(id)).isEqualTo("attempt 3 of 3 failed: 500; no more tries");
        assertThat(SHOP.received("/broken")).hasSize(3);
    }

    @Test
    void sendsExactlyTheContractsHeadersAndKeepsTheTraceToItself() {
        var endpoint = register(merchant, shopUrl("/headers"));
        var traceId = "4bf92f3577b34da6a3ce929d0e0e4736";
        var id = deliveryFor(merchant, endpoint.path("id").asString(), "00-" + traceId + "-00f067aa0ba902b7-01");

        awaitStatus(id, "delivered");
        var request = SHOP.received("/headers").getFirst();
        assertThat(request.headers().keySet()).extracting(String::toLowerCase).containsExactlyInAnyOrder("host",
                "content-type", "content-length", "user-agent", "connection", "copperbell-signature", "copperbell-event-id");
        assertThat(request.headers().getFirst("Content-Type")).isEqualTo("application/json");
        assertThat(request.headers().getFirst("User-Agent")).isEqualTo("Copperbell-Webhooks/1");
        var signature = request.headers().getFirst("Copperbell-Signature");
        var at = Instant.ofEpochSecond(Long.parseLong(signature.substring(2, signature.indexOf(','))));
        assertThat(signature).isEqualTo(Signature.header(endpoint.path("secret").asString(), at,
                request.body().getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(spans.getFinishedSpanItems())
                .anySatisfy(span -> {
                    assertThat(span.getName()).isEqualTo("webhook attempt");
                    assertThat(span.getTraceId()).isEqualTo(traceId);
                    assertThat(span.getStatus().getStatusCode()).isNotEqualTo(StatusCode.ERROR);
                }));
    }

    @Test
    void aHostThatMovesInsideTheNetworkAfterRegistrationIsNotCalled() {
        dns.names.put("rebound.test", "93.184.215.14");
        var endpoint = register(merchant, "http://rebound.test:" + SHOP.port() + "/rebound").path("id").asString();
        dns.names.put("rebound.test", "127.0.0.1");
        var id = deliveryFor(merchant, endpoint, null);

        awaitStatus(id, "failed");
        assertThat(SHOP.received("/rebound")).isEmpty();
        assertThat(get(merchant, "/dashboard/webhook-deliveries/" + id).path("lastError").asString())
                .isEqualTo("not sent: the host resolves to an internal address");
    }

    @Test
    void deletingAnEndpointEndsItsDeliveriesAndKeepsTheirLog() {
        SHOP.answers("/deleted", 503);
        var endpoint = register(merchant, shopUrl("/deleted")).path("id").asString();
        workers.stop();
        var waiting = deliveryFor(merchant, endpoint, null);
        var underWay = deliveryFor(merchant, endpoint, null);
        var claimed = deliveries.claim(500).stream().filter(c -> c.id() == underWay).findFirst().orElseThrow();

        assertThat(call(HttpMethod.DELETE, merchant, "/dashboard/webhook-endpoints/" + endpoint, null).getStatusCode()
                .value()).isEqualTo(204);
        deliveries.record(claimed, new Outcome(Instant.now(), 5, 503, null));     // the attempt ends after the deletion
        workers.start();

        for (var id : List.of(waiting, underWay)) {
            var delivery = get(merchant, "/dashboard/webhook-deliveries/" + id);
            assertThat(delivery.path("status").asString()).isEqualTo("failed");
            assertThat(delivery.path("lastError").asString()).isEqualTo("endpoint deleted");
            assertThat(delivery.path("url").asString()).isEqualTo(shopUrl("/deleted"));
        }
        assertThat(SHOP.received("/deleted")).isEmpty();
    }

    @Test
    void anotherMerchantsDeliveriesAreNotFound() {
        var mine = register(merchant, shopUrl("/mine")).path("id").asString();
        var id = deliveryFor(merchant, mine, null);
        awaitStatus(id, "delivered");
        var payment = get(merchant, "/dashboard/webhook-deliveries/" + id).path("paymentIntent").asString();
        assertThat(get(merchant, "/dashboard/payments/" + payment + "/webhooks").path("items")).hasSize(1);

        var other = newMerchant();
        var refused = call(HttpMethod.GET, other, "/dashboard/webhook-deliveries/" + id, null);
        assertThat(refused.getStatusCode().value()).isEqualTo(404);
        assertThat(refused.getBody().path("code").asString()).isEqualTo("not-found");
        assertThat(get(other, "/dashboard/webhook-deliveries").path("items")).isEmpty();
        assertThat(get(other, "/dashboard/webhook-deliveries?endpointId=" + mine).path("items")).isEmpty();
        assertThat(get(other, "/dashboard/payments/" + payment + "/webhooks").path("items")).isEmpty();
    }

    @Test
    void theLogIsReadInPagesNewestFirst() {
        var endpoint = insertEndpoint("/pages");
        var ids = new ArrayList<String>();
        for (int i = 0; i < 5; i++) {
            ids.addFirst(String.valueOf(deliveryFor(merchant, endpoint, null)));
        }
        ids.forEach(id -> awaitStatus(Long.parseLong(id), "delivered"));

        var seen = new ArrayList<String>();
        var cursor = "";
        for (int page = 0; page < 3; page++) {
            var answer = get(merchant, "/dashboard/webhook-deliveries?status=delivered&limit=2" + cursor);
            answer.path("items").forEach(d -> seen.add(d.path("id").asString()));
            cursor = "&cursor=" + answer.path("nextCursor").asString("none");
        }
        assertThat(seen).containsExactlyElementsOf(ids);
        assertThat(cursor).isEqualTo("&cursor=none");

        for (var bad : List.of("cursor=MTIz", "cursor=%00", "status=lost", "limit=0", "limit=101", "limit=many",
                "endpointId=%00")) {
            var refused = call(HttpMethod.GET, merchant, "/dashboard/webhook-deliveries?" + bad, null);
            assertThat(refused.getStatusCode().value()).as(bad).isEqualTo(400);
            assertThat(refused.getBody().path("code").asString()).as(bad).isEqualTo("invalid-request");
            assertThat(refused.getBody().path("errors").get(0).path("field").asString()).as(bad)
                    .isEqualTo(bad.substring(0, bad.indexOf('=')));
        }
        for (var bad : List.of("0x1", "99999999999999999999")) {
            assertThat(call(HttpMethod.GET, merchant, "/dashboard/webhook-deliveries/" + bad, null).getStatusCode().value())
                    .as(bad).isEqualTo(404);
        }
    }

    @Test
    void oldFinishedDeliveriesAreDeletedAndPendingOnesKept() {
        var endpoint = register(merchant, shopUrl("/old")).path("id").asString();
        var old = deliveryFor(merchant, endpoint, null);
        var recent = deliveryFor(merchant, endpoint, null);
        awaitStatus(old, "delivered");
        awaitStatus(recent, "delivered");
        workers.stop();
        var waiting = deliveryFor(merchant, endpoint, null);
        jdbc.sql("UPDATE deliveries SET finished_at = now() - interval '31 days' WHERE id = :id").param("id", old).update();
        jdbc.sql("UPDATE events SET received_at = now() - interval '31 days' WHERE merchant_id = :m").param("m", merchant)
                .update();

        retention.deleteOld();

        assertThat(jdbc.sql("SELECT id FROM deliveries WHERE merchant_id = :m ORDER BY id").param("m", merchant)
                .query(Long.class).list()).containsExactly(recent, waiting);
        assertThat(jdbc.sql("SELECT count(*) FROM events WHERE merchant_id = :m").param("m", merchant)
                .query(Integer.class).single()).isEqualTo(2);
        assertThat(get(merchant, "/v1/webhook-endpoints").path("items")).hasSize(1);
    }

    private String facts(long id) {
        return get(merchant, "/dashboard/webhook-deliveries/" + id).path("facts").path(0).path("text").asString("");
    }

    private Claimed claim(long id) {
        return deliveries.claim(500).stream().filter(c -> c.id() == id).findFirst().orElseThrow();
    }

    private void expireLease(long id) {
        jdbc.sql("UPDATE deliveries SET lease_until = now() - interval '1 second' WHERE id = :id").param("id", id).update();
    }

    /** More endpoints than a merchant may register: the row as registration writes it, under another merchant's name. */
    private String insertEndpoint(String path) {
        var id = register(newMerchant(), shopUrl(path)).path("id").asString();
        jdbc.sql("UPDATE endpoints SET merchant_id = :m WHERE id = :id").param("m", merchant).param("id", id).update();
        return id;
    }

    static <T> List<T> atOnce(int threads, Callable<T> work) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<T>>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return work.call();
                }));
            }
            start.countDown();
            var results = new ArrayList<T>();
            for (var future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }
}
