package com.engineeringwithspringboot.showcase.digitalwallet.outside.network;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.FakePennywell.Received;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.OutsideTest;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Together;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;

/** What the outside world does wrong, and that it keeps its word in spite of it. */
class FaultsTest extends OutsideTest {

    private static final Duration SOON = Duration.ofSeconds(10);

    private final String reference = Ids.next("co_");

    @Test
    void anEventTellsOfEachChangeSignedAsTheContractSays() throws Exception {
        charge(reference, 2000);
        await().atMost(SOON).until(() -> received(reference).size() == 1);

        var event = received(reference).getFirst();
        var body = json.readTree(event.body());
        assertThat(body.path("type").asString()).isEqualTo("charge.succeeded");
        assertThat(body.path("id").asString()).matches("evt_[0-9A-Za-z]{24}");
        assertThat(body.path("created").isIntegralNumber()).isTrue();
        assertThat(body.at("/data/object/amount").asLong()).isEqualTo(2000);
        assertThat(body.at("/data/object/status").asString()).isEqualTo("succeeded");
        assertThat(body.at("/data/object/id").asString()).startsWith("ch_");
        assertSigned(event);
        await().atMost(SOON).until(() -> state(0).equals("delivered"));
        assertThat(events(reference).getFirst().path("attempts").asInt()).isEqualTo(1);
    }

    /** Quiet while it is asked to pay, while it is asked about it, when the payment ends, and when it comes back. */
    @Test
    void whileQuietItDoesEverythingAndSaysNothing() throws Exception {
        faults(Map.of("quiet", true));

        var answers = Together.run(4, i -> switch (i) {
            case 0 -> timed(() -> payout(reference, 2000));
            case 1 -> timed(() -> network(HttpMethod.GET, "/v1/payouts?reference=" + reference, null, null));
            case 2 -> timed(() -> network(HttpMethod.POST, "/v1/payment-methods", null, Map.of("token", "test-card")));
            default -> timed(() -> network(HttpMethod.POST, "/v1/charges", reference, "{}"));      // a 400, otherwise
        });
        assertThat(answers).allSatisfy(answer -> {
            assertThat(answer.answer().getStatusCode().value()).isEqualTo(504);
            assertThat(answer.answer().getBody().path("code").asString()).isEqualTo("network-quiet");
            assertThat(answer.millis()).as("held, not refused").isGreaterThanOrEqualTo(900);
        });

        var payout = records(reference).path("payouts").get(0);
        assertThat(payout.path("status").asString()).as("the bank did what it was asked").isEqualTo("paid");
        assertThat(state(0)).isEqualTo("lost");
        assertThat(sendBack(payout).getStatusCode().value()).as("the controls work").isEqualTo(200);
        assertThat(events(reference)).extracting(e -> e.path("state").asString()).containsExactly("lost", "lost");
        assertThat(faultsNow().path("lostEvents").asInt()).isEqualTo(2);

        faults(Map.of("quiet", false));
        var asked = timed(() -> payout(reference, 2000));
        assertThat(asked.millis()).isLessThan(900);
        assertThat(asked.answer().getStatusCode().value()).as("the same one").isEqualTo(200);
        assertThat(network(HttpMethod.GET, "/v1/payouts?reference=" + reference, null, null).getBody().path("items").size())
                .isEqualTo(1);
        assertThat(received(reference)).as("lost is lost").isEmpty();
    }

    /** An event that is being retried when the network goes quiet is lost as well. */
    @Test
    void goingQuietLosesWhatWasStillToBeSent() {
        PENNYWELL.eventsAnswer = 503;
        charge(reference, 100);
        await().atMost(SOON).until(() -> !received(reference).isEmpty());
        faults(Map.of("quiet", true));
        await().atMost(SOON).until(() -> state(0).equals("lost"));
    }

    @Test
    void lostEventsAreSentWhenAskedForOldestFirstAndOnlyOnce() throws Exception {
        faults(Map.of("quiet", true));
        var other = Ids.next("tu_");
        settled(charge(reference, 100), reference);
        settled(charge(other, 200), other);
        faults(Map.of("quiet", false));
        var payout = Ids.next("co_");
        assertThat(faults(Map.of("loseNextEvent", true)).path("loseNextEvent").asBoolean()).isTrue();
        payout(payout, 300);
        await().atMost(SOON).until(() -> faultsNow().path("lostEvents").asInt() == 3);
        assertThat(faultsNow().path("loseNextEvent").asBoolean()).as("it happened, so it is off").isFalse();
        assertThat(PENNYWELL.events).isEmpty();

        var sent = Together.run(3, i -> demo(HttpMethod.POST, "/api/demo/network/lost-events/send", null)
                .getBody().path("sent").asInt());

        assertThat(sent.stream().mapToInt(Integer::intValue).sum()).isEqualTo(3);
        assertThat(PENNYWELL.events).extracting(Received::reference).containsExactlyInAnyOrder(reference, other, payout);
        for (var event : PENNYWELL.events) {
            assertSigned(event);
        }
        assertThat(received(reference).getFirst().id()).isEqualTo(events(reference).getFirst().path("id").asString());
        assertThat(state(0)).isEqualTo("delivered");
        assertThat(faultsNow().path("lostEvents").asInt()).isZero();
    }

    @Test
    void theNextEventCanBeSentTwiceUnderTwoIds() {
        faults(Map.of("repeatNextEvent", true));
        charge(reference, 100);
        await().atMost(SOON).until(() -> received(reference).size() == 2);

        assertThat(received(reference)).extracting(Received::id).doesNotHaveDuplicates();
        assertThat(received(reference)).extracting(e -> json.readTree(e.body()).path("data")).containsOnly(
                json.readTree(received(reference).getFirst().body()).path("data"));
        assertThat(events(reference)).hasSize(2);
        assertThat(faultsNow().path("repeatNextEvent").asBoolean()).isFalse();

        var next = Ids.next("tu_");
        charge(next, 100);
        await().atMost(SOON).until(() -> !received(next).isEmpty());
        await().during(Duration.ofMillis(500)).atMost(SOON).until(() -> received(next).size() == 1);
    }

    @Test
    void theNextPayoutFailsAndTheOneAfterItDoesNot() {
        faults(Map.of("failNextPayout", true));
        var failed = settled(payout(reference, 1000), reference);
        assertThat(failed.path("status").asString()).isEqualTo("failed");
        assertThat(failed.path("failureCode").asString()).isEqualTo("account_closed");
        assertThat(faultsNow().path("failNextPayout").asBoolean()).isFalse();
        var next = Ids.next("co_");
        assertThat(settled(payout(next, 1000), next).path("status").asString()).isEqualTo("paid");
    }

    /** The next one that succeeds: a declined card doesn't use it up. */
    @Test
    void theNextCardIsChargedOneTooMuch() {
        faults(Map.of("overchargeNextCard", true));
        var declined = Ids.next("tu_");
        settled(network(HttpMethod.POST, "/v1/charges", declined, payment("npm_test_card_declined", 1000, declined)), declined);
        assertThat(settled(charge(reference, 1000), reference).path("amount").asLong()).isEqualTo(1100);
        assertThat(charge(reference, 1000).getStatusCode().value()).as("still the request it was").isEqualTo(200);
        var next = Ids.next("tu_");
        assertThat(settled(charge(next, 1000), next).path("amount").asLong()).isEqualTo(1000);
    }

    @Test
    void aPaidPayoutCanBeSentBackOnce() throws Exception {
        var processing = payout(reference, 1000).getBody();
        assertThat(sendBack(processing).getBody().path("code").asString()).as("it isn't paid yet").isEqualTo("payout-not-paid");
        var paid = settled(null, reference);

        var answers = Together.run(5, i -> sendBack(paid));

        assertThat(answers).extracting(a -> a.getStatusCode().value()).containsExactlyInAnyOrder(200, 409, 409, 409, 409);
        assertThat(sendBack(paid).getBody().path("code").asString()).isEqualTo("payout-not-paid");
        assertThat(records(reference).path("payouts").get(0).path("status").asString()).isEqualTo("returned");
        assertThat(events(reference)).extracting(e -> e.path("type").asString()).containsExactly("payout.returned", "payout.paid");
        assertThat(demo(HttpMethod.POST, "/api/demo/network/payouts/" + Ids.next("po_") + "/send-back", null)
                .getStatusCode().value()).isEqualTo(404);
        assertThat(demo(HttpMethod.POST, "/api/demo/network/payouts/x/send-back", null).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void anEventNobodyTakesIsTriedAgainAndThenGivenUp() {
        PENNYWELL.eventsAnswer = 503;
        charge(reference, 100);
        await().atMost(SOON).until(() -> state(0).equals("given_up"));
        assertThat(events(reference).getFirst().path("attempts").asInt()).isEqualTo(4);
        assertThat(received(reference)).hasSize(4).extracting(Received::id).containsOnly(received(reference).getFirst().id());
    }

    /** Rows as a stop leaves them: a payout that came due while nobody was here, and an event whose try never ended. */
    @Test
    void whatCameDueWhileItWasAwayHappensAfterAll() {
        var tried = Ids.next("evt_");
        db.sql("""
                INSERT INTO payouts (id, idempotency_key, reference, payment_method, asked, amount, created_at, settles_at)
                VALUES (:id, :ref, :ref, 'npm_test_bank', 2000, 2000, now() - interval '1 hour', now() - interval '59 minutes')""")
                .param("id", Ids.next("po_")).param("ref", reference).update();
        db.sql("""
                INSERT INTO events (id, type, reference, body, state, attempts, next_attempt_at)
                VALUES (:id, 'charge.succeeded', :ref, :body, 'waiting', 2, now() - interval '59 minutes')""")
                .param("id", tried).param("ref", "tu_before-" + reference)
                .param("body", "{\"id\":\"" + tried + "\",\"data\":{\"object\":{\"reference\":\"tu_before\"}}}").update();

        await().atMost(SOON).until(() -> received(reference).size() == 1 && state(0).equals("delivered"));
        assertThat(records(reference).path("payouts").get(0).path("status").asString()).isEqualTo("paid");
        await().atMost(SOON).until(() -> PENNYWELL.events.stream().anyMatch(e -> e.id().equals(tried)));
        await().atMost(SOON).until(() -> events("tu_before-" + reference).getFirst().path("attempts").asInt() == 3
                && events("tu_before-" + reference).getFirst().path("state").asString().equals("delivered"));
    }

    @Test
    void onlyTheFieldsSentChange() {
        faults(Map.of("failNextPayout", true));
        var now = faults(Map.of("repeatNextEvent", true));
        assertThat(now.path("failNextPayout").asBoolean() && now.path("repeatNextEvent").asBoolean()).isTrue();
        assertThat(now.path("quiet").asBoolean()).isFalse();
        assertThat(demo(HttpMethod.PUT, "/api/demo/network/faults", Map.of("loud", true)).getStatusCode().value()).isEqualTo(400);
        assertThat(demo(HttpMethod.PUT, "/api/demo/network/faults", Map.of("quiet", "yes")).getStatusCode().value()).isEqualTo(400);
    }

    private record Timed(ResponseEntity<JsonNode> answer, long millis) {
    }

    private static Timed timed(java.util.function.Supplier<ResponseEntity<JsonNode>> call) {
        long start = System.nanoTime();
        var answer = call.get();
        return new Timed(answer, (System.nanoTime() - start) / 1_000_000);
    }

    private JsonNode faultsNow() {
        return demo(HttpMethod.GET, "/api/demo/network/faults", null).getBody();
    }

    private ResponseEntity<JsonNode> sendBack(JsonNode payout) {
        return demo(HttpMethod.POST, "/api/demo/network/payouts/" + payout.path("id").asString() + "/send-back", null);
    }

    private String state(int newest) {
        var events = events(reference);
        return events.size() <= newest ? "" : events.get(newest).path("state").asString();
    }

    /** The charge or payout once it has ended, and its events have been written with it. */
    private JsonNode settled(ResponseEntity<JsonNode> created, String reference) {
        var list = List.of("charges", "payouts");
        await().atMost(SOON).until(() -> list.stream().map(records(reference)::path).flatMap(JsonNode::valueStream)
                .anyMatch(p -> !p.path("status").asString().equals("processing")));
        return list.stream().map(records(reference)::path).flatMap(JsonNode::valueStream).findFirst().orElseThrow();
    }

    private static void assertSigned(Received event) throws Exception {
        assertThat(event.signature()).matches("t=[0-9]+,v1=[0-9a-f]{64}");
        var time = event.signature().substring(2, event.signature().indexOf(','));
        assertThat(Long.parseLong(time)).isCloseTo(System.currentTimeMillis() / 1000, org.assertj.core.data.Offset.offset(10L));
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(UTF_8), "HmacSHA256"));
        assertThat(event.signature()).endsWith(HexFormat.of().formatHex(mac.doFinal((time + "." + event.body()).getBytes(UTF_8))));
    }
}
