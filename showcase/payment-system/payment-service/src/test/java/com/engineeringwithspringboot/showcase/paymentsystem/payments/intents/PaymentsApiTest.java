package com.engineeringwithspringboot.showcase.paymentsystem.payments.intents;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.idempotency.IdempotencyKeys;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.PaymentsTest;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.VaultStub.Answer;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class PaymentsApiTest extends PaymentsTest {

    @Autowired
    private IdempotencyKeys keys;

    @Test
    void anotherMerchantsPaymentDoesNotExist() {
        var payment = api.newPayment(merchant);
        var stranger = merchants.onboard("Stranger").id();

        for (var reply : List.of(api.payment(stranger, payment), api.get("/dashboard/payments/" + payment, stranger),
                api.cancel(stranger, payment), api.post("/dashboard/payments/" + payment + "/cancel", stranger, null, null),
                api.charge(stranger, payment, vault.approved(), null), api.charge(stranger, payment, vault.approved(), "k"),
                api.payment(merchant, Ids.next("pi_")), api.payment(merchant, "pi_1"), api.payment(merchant, "pi_%20"))) {
            assertThat(reply.status()).isEqualTo(404);
            assertThat(reply.get("/code")).isEqualTo("not-found");
        }
        assertThat(api.get("/dashboard/payments", stranger).json().path("items")).isEmpty();
        assertThat(paymentStatus(payment)).isEqualTo("requires_payment_method");
        assertThat(attempts(payment)).isZero();
        assertThat(api.get("/dashboard/payments/" + payment, merchant).json()).isEqualTo(api.payment(merchant, payment).json());
    }

    @Test
    void creatingWithAKeyTwiceIsOnePayment() {
        var body = "{\"amount\":2499,\"currency\":\"eur\",\"description\":\"Café mug\"}";
        var first = api.post("/v1/payment-intents", merchant, body, "new-1");
        api.charge(merchant, first.get("/id"), vault.approved(), null);

        var again = api.post("/v1/payment-intents", merchant, body, "new-1");

        assertThat(first.status()).isEqualTo(201);
        assertThat(first.get("/description")).isEqualTo("Café mug");
        assertThat(first.json().path("transactions").isArray()).isTrue();
        assertThat(first.json().has("lastError")).as("null, not left out").isTrue();
        assertThat(again.status()).isEqualTo(201);
        assertThat(again.get("/id")).isEqualTo(first.get("/id"));
        assertThat(again.get("/status")).as("as it is now").isEqualTo("succeeded");
        assertThat(jdbc.sql("SELECT count(*) FROM payment_intents WHERE merchant_id = :m").param("m", merchant)
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void cancelingTwiceIsOneChange() {
        var payment = api.newPayment(merchant);

        assertThat(api.cancel(merchant, payment).get("/status")).isEqualTo("canceled");
        assertThat(api.cancel(merchant, payment).status()).isEqualTo(200);
        assertThat(changes(payment)).containsExactly("payment requires_payment_method", "payment canceled");

        var paid = api.newPayment(merchant);
        api.charge(merchant, paid, vault.approved(), null);
        var refused = api.cancel(merchant, paid);
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.get("/code")).isEqualTo("payment-not-cancelable");
        assertThat(refused.get("/paymentStatus")).isEqualTo("succeeded");
    }

    @Test
    void pagesNeitherRepeatNorSkipWhilePaymentsArrive() {
        var all = new ArrayList<String>();
        for (int i = 0; i < 7; i++) {
            all.addFirst(api.newPayment(merchant));
        }
        jdbc.sql("UPDATE payment_intents SET created_at = (SELECT max(created_at) FROM payment_intents WHERE merchant_id = :m) WHERE merchant_id = :m")
                .param("m", merchant).update();                     // all at the same microsecond: the id decides

        var seen = new ArrayList<String>();
        String cursor = null;
        do {
            var page = api.get("/dashboard/payments?limit=3" + (cursor == null ? "" : "&cursor=" + cursor), merchant);
            assertThat(page.status()).isEqualTo(200);
            seen.addAll(ids(page.json()));
            cursor = page.get("/nextCursor");
            api.newPayment(merchant);
        } while (cursor != null);

        assertThat(seen).containsExactlyInAnyOrderElementsOf(all);
    }

    @Test
    void theListShowsTheLatestCardAndFiltersByStatus() {
        var open = api.newPayment(merchant);
        var paid = api.newPayment(merchant);
        api.charge(merchant, paid, vault.token(Answer.DECLINED), null);
        api.charge(merchant, paid, vault.approved(), null);

        var list = api.get("/dashboard/payments", merchant);
        assertThat(ids(list.json())).containsExactly(paid, open);
        assertThat(list.get("/items/0/card/last4")).isEqualTo("4242");
        assertThat(list.get("/items/0/attempts")).isEqualTo("2");
        assertThat(list.json().at("/items/1/card").isNull()).isTrue();
        assertThat(list.json().path("nextCursor").isNull()).isTrue();
        assertThat(ids(api.get("/dashboard/payments?status=succeeded", merchant).json())).containsExactly(paid);
    }

    @ParameterizedTest
    @CsvSource({"status=paid, status", "limit=0, limit", "limit=101, limit", "limit=many, limit", "cursor=many, cursor",
            "cursor=, cursor", "cursor=OTk5OTk5OTk5OTk5OTk5OTk5OTkucGlfMDEyMzQ1Njc4OWFiY2RlZkFCQ0RFRmdo, cursor"})
    void aListParameterThatIsWrongIsNamedAndNotRepeated(String query, String field) {
        var reply = api.get("/dashboard/payments?" + query, merchant);

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.get("/code")).isEqualTo("invalid-request");
        assertThat(reply.get("/errors/0/field")).isEqualTo(field);
        assertThat(reply.text()).doesNotContain("many");
    }

    @ParameterizedTest(name = "{index}: {1}")        // the bodies stay out of the report: one holds a card number
    @CsvSource(delimiter = '|', value = {
            "{\"amount\":0,\"currency\":\"usd\"}|amount", "{\"amount\":100000000,\"currency\":\"usd\"}|amount",
            "{\"amount\":24.99,\"currency\":\"usd\"}|amount", "{\"amount\":\"2499\",\"currency\":\"usd\"}|amount",
            "{\"currency\":\"usd\"}|amount", "{\"amount\":1,\"currency\":\"USD\"}|currency", "{\"amount\":1}|currency",
            "{\"amount\":1,\"currency\":\"usd\",\"description\":\"a\\u0000b\"}|description",
            "{\"amount\":1,\"currency\":\"usd\",\"card\":{\"number\":\"4242424242424242\"}}|card"})
    void aPaymentThatIsWrongIsRefused(String body, String field) {
        var reply = api.post("/v1/payment-intents", merchant, body, null);

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.get("/errors/0/field")).isEqualTo(field);
        assertThat(reply.text()).doesNotContain("4242");
    }

    @Test
    void aCardInsteadOfATokenIsRefusedBeforeAnythingHappens() {
        var payment = api.newPayment(merchant);
        var path = "/v1/payment-intents/" + payment + "/transactions";

        for (var body : List.of("{\"card\":{\"number\":\"4242424242424242\"}}", "{\"paymentMethod\":\"4242424242424242\"}", "{}", "")) {
            var reply = api.post(path, merchant, body, "k");
            assertThat(reply.status()).isEqualTo(400);
            assertThat(reply.text()).doesNotContain("4242");
        }
        assertThat(attempts(payment)).isZero();
        assertThat(vault.asked(payment)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "two words"})
    void aKeyThatIsWrongIsRefusedByItsHeadersName(String key) {
        var reply = api.post("/v1/payment-intents", merchant, "{\"amount\":1,\"currency\":\"usd\"}", key);

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.get("/errors/0/field")).isEqualTo("Idempotency-Key");
        assertThat(api.post("/v1/payment-intents", merchant, "{\"amount\":1,\"currency\":\"usd\"}", "k".repeat(256)).status())
                .isEqualTo(400);
    }

    @Test
    void withoutAMerchantItIsTheGatewaysBug() {
        assertThat(api.get("/dashboard/payments", null).status()).isEqualTo(400);
        assertThat(api.get("/dashboard/change-stream", null).status()).isEqualTo(200);
    }

    @Test
    void oldIdempotencyKeysAreDeleted() {
        for (var key : List.of("old", "young")) {
            api.post("/v1/payment-intents", merchant, "{\"amount\":1,\"currency\":\"usd\"}", key);
        }
        jdbc.sql("UPDATE idempotency_keys SET created_at = now() - interval '8 days' WHERE merchant_id = :m AND key = 'old'")
                .param("m", merchant).update();

        keys.deleteOld();

        assertThat(jdbc.sql("SELECT key FROM idempotency_keys WHERE merchant_id = :m").param("m", merchant)
                .query(String.class).list()).containsExactly("young");
    }

    private static List<String> ids(JsonNode page) {
        return StreamSupport.stream(page.path("items").spliterator(), false).map(i -> i.path("id").asString()).toList();
    }
}
