package com.engineeringwithspringboot.showcase.digitalwallet.funding;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Api;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Contract;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FundingTest;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Together;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Keys, ownership, lists and refusals: the same for top-ups and cash-outs. */
@ExtendWith(OutputCaptureExtension.class)
class ApiTest extends FundingTest {

    private static String method(Person person, String path) {
        return path.endsWith("top-ups") ? person.card() : person.bank();
    }

    private static String atNetwork(Person person, String path) {
        return path.endsWith("top-ups") ? person.cardAtNetwork() : person.bankAtNetwork();
    }

    private static String operation(String path) {
        return path.endsWith("top-ups") ? "charge" : "payout";
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/top-ups", "/api/cash-outs"})
    void theSameKeyWithTheSameRequestIsTheSameOne(String path) {
        var ada = person(9_000);
        var body = Api.body(method(ada, path), 1_000);
        var replies = Together.run(5, i -> api.post(ada.userId(), "k", path, body));
        assertThat(replies).extracting(Api.Reply::status).containsOnlyOnce(202).containsOnly(202, 200);
        assertThat(replies).extracting(reply -> reply.text("id")).containsOnly(replies.getFirst().text("id"));
        assertThat(NETWORK.count(replies.getFirst().text("id"))).isOne();

        // also while nobody else answers
        WALLET.on("account", ada.userId(), Stub.unreached());
        assertThat(api.post(ada.userId(), "k", path, body).status()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/top-ups", "/api/cash-outs"})
    void theSameKeyWithAnotherRequestIsRefused(String path) {
        var ada = person(9_000);
        assertThat(api.post(ada.userId(), "k", path, Api.body(method(ada, path), 1_000)).status()).isEqualTo(202);
        var other = api.post(ada.userId(), "k", path, Api.body(method(ada, path), 1_001));
        assertThat(other.status()).isEqualTo(422);
        assertThat(other.text("code")).isEqualTo("idempotency-key-reused");
        assertThat(api.post(ada.userId(), "k", path, Api.body("pm_other", 1_000)).text("code"))
                .isEqualTo("idempotency-key-reused");
        assertThat(NETWORK.calls(operation(path), atNetwork(ada, path))).isOne();
    }

    @Test
    void aKeyBelongsToOnePersonAndOnePath() {
        var ada = person(9_000);
        var ben = person(9_000);
        assertThat(api.topUp(ada, "k", 1_000).status()).isEqualTo(202);
        assertThat(api.cashOut(ada, "k", 1_000).status()).isEqualTo(202);
        assertThat(api.topUp(ben, "k", 2_000).status()).isEqualTo(202);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/top-ups", "/api/cash-outs"})
    void aKeyIsNeeded(String path) {
        var ada = person(9_000);
        for (var key : new String[] {null, "two words", "k".repeat(256)}) {
            var reply = api.post(ada.userId(), key, path, Api.body(method(ada, path), 1_000));
            assertThat(reply.status()).isEqualTo(400);
            assertThat(reply.body().at("/errors/0/field").asString()).isEqualTo("Idempotency-Key");
        }
        assertThat(NETWORK.calls(operation(path), atNetwork(ada, path))).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/top-ups", "/api/cash-outs"})
    void somebodyElsesIsNotFound(String path) {
        var ada = person(9_000);
        var carol = person(0);
        var id = api.post(ada.userId(), "k", path, Api.body(method(ada, path), 1_000)).text("id");
        assertThat(api.get(ada.userId(), path + "/" + id).status()).isEqualTo(200);
        var reply = api.get(carol.userId(), path + "/" + id);
        assertThat(reply.status()).isEqualTo(404);
        assertThat(reply.text("code")).isEqualTo("not-found");
        assertThat(api.get(carol.userId(), path).body().required("items")).isEmpty();
    }

    @Test
    void somebodyElsesCardOrTheWrongKindIsUnusable() {
        var ada = person(9_000);
        var ben = person(9_000);
        for (var body : List.of(Api.body(ben.card(), 1_000), Api.body(ada.bank(), 1_000), Api.body("pm_none", 1_000))) {
            var reply = api.post(ada.userId(), Ids.next("k"), "/api/top-ups", body);
            assertThat(reply.status()).isEqualTo(422);
            assertThat(reply.text("code")).isEqualTo("payment-method-unusable");
        }
        assertThat(api.post(ada.userId(), "k", "/api/cash-outs", Api.body(ada.card(), 1_000)).text("code"))
                .isEqualTo("payment-method-unusable");
        assertThat(count("SELECT count(*) FROM top_ups WHERE user_id = ?", ada.userId())).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"/api/top-ups | 99", "/api/top-ups | 1000001", "/api/cash-outs | 0", "/api/top-ups | 1.5",
            "/api/top-ups | \"500\"", "/api/top-ups | null", "/api/cash-outs | 1000001"})
    void amountsAreWholeCentsWithinLimits(String path, String amount) {
        var ada = person(9_000);
        var reply = api.post(ada.userId(), "k", path,
                "{\"paymentMethodId\":\"" + method(ada, path) + "\",\"amount\":" + amount + "}");
        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.body().at("/errors/0/field").asString()).isEqualTo("amount");
    }

    @Test
    void theOperatorHasNoWallet_andNobodyIsNobody() {
        assertThat(api.get("operator", "/api/top-ups").text("code")).isEqualTo("wrong-role");
        assertThat(api.get("somebody", "/api/cash-outs").status()).isEqualTo(400);
        assertThat(api.get(person(0).userId(), "/api/books/network").text("code")).isEqualTo("wrong-role");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/top-ups", "/api/cash-outs"})
    void listsAreNewestFirstInPages(String path) {
        var ada = person(9_000);
        var made = new ArrayList<String>();
        for (int i = 0; i < 5; i++) {
            made.addFirst(api.post(ada.userId(), "k" + i, path, Api.body(method(ada, path), 100 + i)).text("id"));
        }
        var seen = new ArrayList<String>();
        String cursor = null;
        do {
            var page = api.get(ada.userId(), path + "?limit=2" + "&cursor=" + (cursor == null ? "" : cursor));
            assertThat(page.status()).isEqualTo(200);
            page.body().required("items").forEach(item -> {
                Contract.fits(path.endsWith("top-ups") ? "TopUp" : "CashOut", item);
                seen.add(item.required("id").asString());
            });
            cursor = page.text("nextCursor");
        } while (cursor != null);
        assertThat(seen).isEqualTo(made);
        for (var bad : List.of("?cursor=nonsense", "?limit=0", "?limit=101", "?cursor=" + cursorOf("other:1:tu_1"))) {
            assertThat(api.get(ada.userId(), path + bad).status()).as(bad).isEqualTo(400);
        }
    }

    private static String cursorOf(String text) {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes());
    }

    // ── linked cards and banks ──

    @Test
    void linkingKeepsTheNetworksIdAndFourDigits() {
        var user = person(0).userId();
        var first = api.post(user, null, "/api/payment-methods", "{\"testToken\":\"test-card\"}");
        assertThat(first.status()).isEqualTo(201);
        Contract.fits("PaymentMethod", first.body());
        assertThat(first.text("last4")).isEqualTo("4242");
        var again = api.post(user, null, "/api/payment-methods", "{\"testToken\":\"test-card\"}");
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.text("id")).isEqualTo(first.text("id"));
        assertThat(api.get(user, "/api/payment-methods").body().required("items")).hasSize(3);
    }

    @Test
    void aNetworkThatDoesNotAnswerLinksNothing() {
        var user = person(0).userId();
        NETWORK.on("link", "test-bank", Stub.unreached());
        var reply = api.post(user, null, "/api/payment-methods", "{\"testToken\":\"test-bank\"}");
        assertThat(reply.status()).isEqualTo(503);
        assertThat(reply.text("code")).isEqualTo("network-unavailable");
        assertThat(api.get(user, "/api/payment-methods").body().required("items")).hasSize(2);
    }

    /** Gap 8: whatever comes, a full number is in no row, no answer and no log line. */
    @Test
    void aFullNumberGoesNowhere(CapturedOutput output) {
        var user = person(0).userId();
        var number = "4000000000000002";
        var typed = api.post(user, null, "/api/payment-methods", "{\"testToken\":\"" + number + "\"}");
        assertThat(typed.status()).isEqualTo(400);
        assertThat(typed.body().toString()).doesNotContain(number);

        NETWORK.last4 = number;
        try {
            var reply = api.post(user, null, "/api/payment-methods", "{\"testToken\":\"test-card\"}");
            assertThat(reply.status()).isEqualTo(503);
            assertThat(reply.body().toString()).doesNotContain(number);
        } finally {
            NETWORK.last4 = null;
        }
        assertThat(output.getAll()).doesNotContain(number);
    }
}
