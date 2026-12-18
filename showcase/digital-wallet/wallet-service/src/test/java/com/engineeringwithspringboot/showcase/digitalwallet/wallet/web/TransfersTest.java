package com.engineeringwithspringboot.showcase.digitalwallet.wallet.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Api.Reply;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.ApiTest;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Held;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Together;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Paying somebody: the journeys J1.2, J2 and J3, at this service's door. */
class TransfersTest extends ApiTest {

    @Test
    void aPaymentIsFinalWhenItAnswers() {
        var ada = person("Ada", 10_000);
        var ben = person("Ben");

        var paid = api.post("/api/transfers", ada.userId(), key(),
                "{\"to\":\"" + ben.handle() + "\",\"amount\":3000,\"note\":\"lunch\"}");

        assertThat(paid.status()).isEqualTo(201);
        assertThat(balance(ada)).isEqualTo(7_000);
        assertThat(balance(ben)).isEqualTo(3_000);
        assertThat(paid.json().get("replayed").asBoolean()).isFalse();
        assertThat(paid.number("/movement/effect")).isEqualTo(-3_000);
        assertThat(paid.get("/movement/other/handle")).isEqualTo(ben.handle());
        assertThat(paid.get("/movement/note")).isEqualTo("lunch");
        assertThat(paid.json().get("entries").toString())
                .isEqualTo("[{\"account\":\"Ada\",\"amount\":-3000},{\"account\":\"Ben\",\"amount\":3000}]");
        assertThat(paid.get("/facts/0/text"))
                .matches("locked 2 accounts in id order, waited \\d+ ms; 2 entries, sum 0; one transaction");
        assertThat(paid.text()).as("a user id opens an account").doesNotContain("usr_", "acc_");
    }

    @Test
    void withoutAKeyNothingMoves() {
        var ada = person("Ada", 1_000);
        var ben = person("Ben");

        var refused = pay(ada, ben, 100, null);

        assertRefused(refused, 400, "invalid-request");
        assertThat(refused.get("/errors/0/field")).isEqualTo("Idempotency-Key");
        assertThat(balance(ada)).isEqualTo(1_000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"two words", ""})
    void aKeyIsPrintableWithoutBlanks(String key) {
        var ada = person("Ada", 1_000);
        var ben = person("Ben");

        var refused = pay(ada, ben, 100, key);

        assertRefused(refused, 400, "invalid-request");
        assertThat(refused.get("/errors/0/field")).isEqualTo("Idempotency-Key");
        assertRefused(pay(ada, ben, 100, "k".repeat(256)), 400, "invalid-request");
        assertThat(pay(ada, ben, 100, "k".repeat(255)).status()).isEqualTo(201);
    }

    @Test
    void fiveCopiesAtOnceAreOnePayment() {
        var ada = person("Ada", 5_000);
        var ben = person("Ben");
        var key = key();

        var answers = Together.run(5, i -> pay(ada, ben, 1_000, key));

        assertThat(answers).extracting(Reply::status).containsExactlyInAnyOrder(201, 200, 200, 200, 200);
        assertThat(answers).extracting(answer -> answer.get("/movement/id")).containsOnly(answers.getFirst().get("/movement/id"));
        assertThat(balance(ada)).isEqualTo(4_000);
    }

    @Test
    void aRepeatSaysWhatTheFirstOneDid() {
        var ada = person("Ada", 5_000);
        var shop = shop("Chloe's Café");
        var key = key();
        var first = pay(ada, shop, 1_000, key);
        assertThat(first.get("/facts/1/text"))
                .matches("credited to part [1-8] of 8 of Chloe's Café's account: no queue on one row");

        var again = pay(ada, shop, 1_000, key);

        assertThat(again.status()).isEqualTo(200);
        assertThat(again.json().get("replayed").asBoolean()).isTrue();
        assertThat(again.json().get("movement")).isEqualTo(first.json().get("movement"));
        assertThat(again.json().get("entries")).isEqualTo(first.json().get("entries"));
        assertThat(again.get("/facts/0/key")).isEqualTo("replayed");
        assertThat(again.get("/facts/0/text")).startsWith("answered from key: first used ").endsWith(" ago, nothing moved");
        assertThat(balance(ada)).isEqualTo(4_000);
    }

    @Test
    void aKeyStandsForOneRequest() {
        var ada = person("Ada", 5_000);
        var ben = person("Ben");
        var key = key();
        pay(ada, ben, 1_000, key);

        assertRefused(pay(ada, ben, 1_001, key), 422, "idempotency-key-reused");
        assertRefused(pay(ada, person("Carol"), 1_000, key), 422, "idempotency-key-reused");
        assertRefused(api.post("/api/transfers", ada.userId(), key,
                "{\"to\":\"" + ben.handle() + "\",\"amount\":1000,\"note\":\"lunch\"}"), 422, "idempotency-key-reused");
        assertThat(api.post("/api/transfers", ada.userId(), key,
                "{\"to\":\"" + ben.handle() + "\",\"amount\":1000,\"note\":\"  \"}").status()).as("a blank note is none").isEqualTo(200);
        assertThat(balance(ada)).isEqualTo(4_000);
    }

    @Test
    void twoPeopleMayUseTheSameKey() {
        var ada = person("Ada", 1_000);
        var ben = person("Ben", 1_000);
        var key = key();

        assertThat(pay(ada, ben, 300, key).status()).isEqualTo(201);
        assertThat(pay(ben, ada, 300, key).status()).as("his own request, not a repeat of hers").isEqualTo(201);
        assertThat(balance(ben)).isEqualTo(1_000);
    }

    /** The card has been charged; the credit must find its key free, whatever its owner sent meanwhile. */
    @Test
    void nobodyCanBlockATopUpWithItsKey() {
        var ada = person("Ada", 1_000);
        var ben = person("Ben");
        var topUp = reference("tu_");

        assertThat(pay(ada, ben, 100, "top-up:" + topUp).status()).isEqualTo(201);
        assertThat(step("top_up", ada, 2_500, topUp).status()).isEqualTo(201);

        assertThat(balance(ada)).isEqualTo(3_400);
    }

    @Test
    void whoHasTooLittleIsToldWhatTheyHave() {
        var ada = person("Ada", 7_000);
        var ben = person("Ben");
        var key = key();

        var refused = pay(ada, ben, 7_001, key);

        assertRefused(refused, 422, "insufficient-funds");
        assertThat(refused.get("/detail")).isEqualTo("You have 70.00");
        assertThat(refused.number("/balance")).isEqualTo(7_000);
        topUp(ada, 1);
        assertThat(pay(ada, ben, 7_001, key).status()).as("the key is free again").isEqualTo(201);
    }

    @Test
    void thePayeeIsSomebodyElseWhoExists() {
        var ada = person("Ada", 1_000);

        assertRefused(pay(ada, ada, 100), 422, "payee-is-payer");
        assertRefused(api.post("/api/transfers", ada.userId(), key(), "{\"to\":\"nobody-here\",\"amount\":1}"), 422, "payee-unknown");
        assertThat(balance(ada)).isEqualTo(1_000);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', value = {
            "{\"to\":\"ben\",\"amount\":0}|amount", "{\"to\":\"ben\",\"amount\":-5}|amount", "{\"to\":\"ben\",\"amount\":1000001}|amount",
            "{\"to\":\"ben\",\"amount\":1.5}|amount", "{\"to\":\"ben\",\"amount\":\"100\"}|amount", "{\"to\":\"ben\"}|amount",
            "{\"to\":\"ben\",\"amount\":99999999999999999999}|amount",
            "{\"amount\":100}|to", "{\"to\":\"sys:funding\",\"amount\":100}|to", "{\"to\":\"ben\",\"amount\":1,\"note\":\"a\\u0000\"}|note",
            "{\"to\":\"ben\",\"amount\":1,\"from\":\"somebody\"}|from"})
    void whatIsWrongIsNamed(String body, String field) {
        var refused = api.post("/api/transfers", person("Ada").userId(), key(), body);

        assertRefused(refused, 400, "invalid-request");
        assertThat(refused.get("/errors/0/field")).isEqualTo(field);
    }

    /** J2.3: both have begun and neither has seen the balance. */
    @Test
    void aCashOutAndATransferDoNotSpendTheSameMoney() throws Exception {
        var dan = person("Dan", 5_000);
        var ben = person("Ben");

        List<Reply> answers;
        try (var held = Held.row(dan.account())) {
            var requests = Together.start(2, i -> i == 0 ? pay(dan, ben, 5_000)
                    : step("cash_out_hold", dan, 5_000, reference("co_")));
            Held.awaitWaiting(2);
            held.release();
            answers = Together.results(requests);
        }

        assertThat(answers).extracting(Reply::status).containsExactlyInAnyOrder(201, 422);
        assertThat(answers).filteredOn(answer -> answer.status() == 422).extracting(answer -> answer.get("/code"))
                .containsExactly("insufficient-funds");
        assertThat(balance(dan)).isZero();
        assertThat(balance(ben) + onHold(dan)).isEqualTo(5_000);
    }

    /** J6.4, with customers still paying: all of it at once, from every part, and what arrives meanwhile stays. */
    @Test
    void aShopSpendsItsWholeBalanceWhileItIsBeingPaid() throws Exception {
        var shop = shop("Chloe's Café");
        var supplier = person("Supplier");
        var customers = IntStream.range(0, 16).mapToObj(i -> person("Customer", 1_000)).toList();
        customers.forEach(customer -> pay(customer, shop, 600));

        List<Reply> answers;
        try (var held = Held.row(shop.account())) {
            var requests = Together.start(17, i -> i == 16 ? pay(shop, supplier, 9_600) : pay(customers.get(i), shop, 100));
            Held.awaitWaiting(17);
            held.release();
            answers = Together.results(requests);
        }

        assertThat(answers).extracting(Reply::status).containsOnly(201);
        assertThat(answers.getLast().json().get("entries").toString())
                .isEqualTo("[{\"account\":\"Chloe's Café\",\"amount\":-9600},{\"account\":\"Supplier\",\"amount\":9600}]");
        assertThat(balance(shop)).isEqualTo(1_600);
        assertThat(balance(supplier)).isEqualTo(9_600);
    }
}
