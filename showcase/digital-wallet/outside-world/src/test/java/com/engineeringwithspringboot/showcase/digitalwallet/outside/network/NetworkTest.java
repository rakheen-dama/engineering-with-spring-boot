package com.engineeringwithspringboot.showcase.digitalwallet.outside.network;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.OutsideTest;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Together;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;

/** Charges and payouts as funding-service sees them. */
class NetworkTest extends OutsideTest {

    private final String reference = Ids.next("tu_");

    @Test
    void aTestTokenIsAlwaysTheSamePaymentMethod() {
        for (var expected : new String[][] {{"test-card", "card", "4242"}, {"test-card-declined", "card", "0002"},
                {"test-bank", "bank", "6789"}}) {
            var first = network(HttpMethod.POST, "/v1/payment-methods", null, Map.of("token", expected[0]));
            assertThat(first.getStatusCode().value()).isEqualTo(201);
            assertThat(first.getBody().path("id").asString()).matches("npm_[a-z0-9_]{1,40}");
            assertThat(first.getBody().path("kind").asString()).isEqualTo(expected[1]);
            assertThat(first.getBody().path("last4").asString()).isEqualTo(expected[2]);
            assertThat(network(HttpMethod.POST, "/v1/payment-methods", null, Map.of("token", expected[0])).getBody())
                    .isEqualTo(first.getBody());
        }
        assertThat(network(HttpMethod.POST, "/v1/payment-methods", null, Map.of("token", "4242424242424242"))
                .getStatusCode().value()).isEqualTo(400);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void oneKeyMakesOneHoweverOftenItComes(Kind kind) {
        var first = create(kind, reference, 2000);
        assertThat(first.getStatusCode().value()).isEqualTo(201);
        assertThat(first.getBody().path("status").asString()).isEqualTo("processing");
        assertThat(first.getBody().has("settledAt") && first.getBody().path("settledAt").isNull()).isTrue();

        var again = create(kind, reference, 2000);
        assertThat(again.getStatusCode().value()).isEqualTo(200);
        assertThat(again.getBody().path("id")).isEqualTo(first.getBody().path("id"));
        awaitStatus(kind, kind == Kind.CHARGE ? "succeeded" : "paid");
        assertThat(create(kind, reference, 2000).getBody().path("status").asString()).as("as it is now")
                .isEqualTo(kind == Kind.CHARGE ? "succeeded" : "paid");

        assertThat(code(create(kind, reference, 2001))).isEqualTo("idempotency-key-reused");
        assertThat(rows(kind)).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void oneKeySentAtOnceMakesOne(Kind kind) throws Exception {
        var answers = Together.run(10, i -> create(kind, reference, 2000));

        assertThat(answers).extracting(a -> a.getStatusCode().value()).filteredOn(s -> s == 201).hasSize(1);
        assertThat(answers).extracting(a -> a.getStatusCode().value()).filteredOn(s -> s == 200).hasSize(9);
        assertThat(answers).extracting(a -> a.getBody().path("id").asString()).containsOnly(
                answers.getFirst().getBody().path("id").asString());
        assertThat(rows(kind)).isEqualTo(1);
        await().atMost(Duration.ofSeconds(10)).until(() -> !received(reference).isEmpty());
        await().during(Duration.ofMillis(700)).atMost(Duration.ofSeconds(3)).until(() -> received(reference).size() == 1);
    }

    @Test
    void theDeclinedCardIsAcceptedAndThenFails() {
        assertThat(network(HttpMethod.POST, "/v1/charges", reference, payment("npm_test_card_declined", 5000, reference))
                .getStatusCode().value()).isEqualTo(201);
        var charge = awaitStatus(Kind.CHARGE, "failed");
        assertThat(charge.path("failureCode").asString()).isEqualTo("card_declined");
        assertThat(charge.path("settledAt").isNull()).isFalse();
    }

    @Test
    void whatIsNoCardOrNoBankIsAClearNoAndNothingIsMade() {
        assertThat(code(network(HttpMethod.POST, "/v1/charges", reference, payment("npm_test_bank", 100, reference))))
                .isEqualTo("charge-refused");
        assertThat(code(network(HttpMethod.POST, "/v1/payouts", reference, payment("npm_test_card", 100, reference))))
                .isEqualTo("payout-refused");
        assertThat(code(network(HttpMethod.POST, "/v1/payouts", reference, payment("npm_gone", 100, reference))))
                .isEqualTo("payout-refused");
        assertThat(rows(Kind.CHARGE) + rows(Kind.PAYOUT)).isZero();

        charge(reference, 100);
        assertThat(code(network(HttpMethod.POST, "/v1/charges", reference, payment("npm_test_bank", 100, reference))))
                .as("a clear no would say that this key made nothing, and it did").isEqualTo("idempotency-key-reused");
    }

    @Test
    void aLookupFindsWhatThereIsAndNothingElse() {
        assertThat(network(HttpMethod.GET, "/v1/payouts?reference=" + reference, null, null).getBody().path("items").size()).isZero();
        payout(reference, 2000);
        var found = network(HttpMethod.GET, "/v1/payouts?reference=" + reference, null, null).getBody();
        assertThat(found.path("items").size()).isEqualTo(1);
        assertThat(found.path("next").isNull()).isTrue();
        assertThat(network(HttpMethod.GET, "/v1/charges?reference=" + reference, null, null).getBody().path("items").size()).isZero();
    }

    @Test
    void allOfThemComeInPagesOldestFirst() {
        var mine = new ArrayList<String>();
        for (int i = 0; i < 5; i++) {
            mine.add(charge(Ids.next("tu_"), 100 + i).getBody().path("id").asString());
        }
        var all = new ArrayList<String>();
        var after = "";
        do {
            var page = network(HttpMethod.GET, "/v1/charges?limit=2" + after, null, null).getBody();
            assertThat(page.path("items").size()).isBetween(1, 2);
            page.path("items").forEach(c -> all.add(c.path("id").asString()));
            after = page.path("next").isNull() ? null : "&after=" + page.path("next").asString();
        } while (after != null);
        assertThat(all).doesNotHaveDuplicates().endsWith(mine.toArray(String[]::new));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"/v1/charges?limit=0", "/v1/charges?limit=501", "/v1/payouts?after=x",
            "/v1/charges?reference=%00"})
    void questionsItDoesNotUnderstandAreRefused(String path) {
        assertThat(network(HttpMethod.GET, java.net.URLDecoder.decode(path, java.nio.charset.StandardCharsets.UTF_8), null, null)
                .getStatusCode().value()).isEqualTo(400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"amount\":1.5,\"paymentMethod\":\"npm_test_card\",\"reference\":\"r\"}",
            "{\"amount\":0,\"paymentMethod\":\"npm_test_card\",\"reference\":\"r\"}",
            "{\"amount\":9223372036854775807,\"paymentMethod\":\"npm_test_card\",\"reference\":\"r\"}",
            "{\"amount\":1,\"paymentMethod\":\"npm_test_card\",\"reference\":\"\"}",
            "{\"amount\":1,\"paymentMethod\":\"npm_test_card\",\"reference\":\"r\",\"currency\":\"EUR\"}"})
    void aRequestThatIsNotOneMakesNothing(String body) {
        assertThat(code(network(HttpMethod.POST, "/v1/charges", reference, body))).isEqualTo("invalid-request");
        assertThat(code(network(HttpMethod.POST, "/v1/charges", null, payment("npm_test_card", 100, reference))))
                .isEqualTo("invalid-request");
        assertThat(rows(Kind.CHARGE)).isZero();
    }

    private ResponseEntity<JsonNode> create(Kind kind, String key, long amount) {
        return kind == Kind.CHARGE ? charge(key, amount) : payout(key, amount);
    }

    private JsonNode awaitStatus(Kind kind, String status) {
        await().atMost(Duration.ofSeconds(10)).until(() -> only(kind).path("status").asString().equals(status));
        return only(kind);
    }

    private JsonNode only(Kind kind) {
        return records(reference).path(kind.table).get(0);
    }

    private long rows(Kind kind) {
        return db.sql("SELECT count(*) FROM " + kind.table + " WHERE idempotency_key = :key").param("key", reference)
                .query(Long.class).single();
    }

    private static String code(ResponseEntity<JsonNode> answer) {
        return answer.getBody().path("code").asString();
    }
}
