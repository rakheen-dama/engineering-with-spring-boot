package com.engineeringwithspringboot.showcase.digitalwallet.funding.books;

import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.refusal;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Stub.unreached;
import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Api.Reply;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Contract;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FakeWallet.Place;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FundingTest;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Together;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Our records, the network's and the ledger's, side by side. Starts from empty books each time. */
class BooksTest extends FundingTest {

    @BeforeEach
    void emptyBooks() {
        jdbc.sql("TRUNCATE network_checks, steps, top_ups, cash_outs").update();
        NETWORK.clear();
        ledger(0, 0, 0);
    }

    private static void ledger(long toppedUp, long onHold, long paidOut) {
        WALLET.totals = Map.of("toppedUp", toppedUp, "onHold", onHold, "paidOut", paidOut);
    }

    private Reply check() {
        return api.post("operator", null, "/api/books/network", "");
    }

    private String credited(Person person, long amount) {
        var id = api.topUp(person, "t" + amount, amount).text("id");
        NETWORK.settle(id, "succeeded");
        api.event("charge.succeeded", id);
        awaitStatus(id, "credited");
        return id;
    }

    private static List<String> differences(JsonNode check) {
        return check.required("differences").valueStream().map(d -> d.required("reference").asString() + " "
                + d.required("there").asLong() + "/" + d.required("here").asLong() + "/" + d.required("booked").asLong() + " "
                + d.required("why").asString()).toList();
    }

    @Test
    void everythingAgrees() {
        assertThat(api.get("operator", "/api/books/network").body().required("check").isNull()).isTrue();
        var ada = person(5_000);
        for (long amount : new long[] {1_000, 2_000, 3_000}) {
            credited(ada, amount);                                                     // two pages at the network
        }
        var paid = api.cashOut(ada, "c", 500).text("id");
        NETWORK.settle(paid, "paid");
        api.event("payout.paid", paid);
        awaitStatus(paid, "paid");
        ledger(6_000, 0, 500);

        var reply = check();
        assertThat(reply.status()).as("%s", reply.body()).isEqualTo(200);
        Contract.fits("NetworkCheck", reply.body());
        assertThat(reply.body().required("agrees").asBoolean()).isTrue();
        assertThat(reply.body().at("/charged/there").asLong()).isEqualTo(6_000);
        assertThat(reply.body().at("/charged/here").asLong()).isEqualTo(6_000);
        assertThat(reply.body().at("/paidOut/there").asLong()).isEqualTo(500);
        assertThat(differences(reply.body())).isEmpty();
        assertThat(api.get("operator", "/api/books/network").body().required("check")).isEqualTo(reply.body());
    }

    private String paid(Person person, long amount) {
        var id = api.cashOut(person, "c" + amount, amount).text("id");
        NETWORK.settle(id, "paid");
        api.event("payout.paid", id);
        awaitStatus(id, "paid");
        awaitRest(id, 1);
        return id;
    }

    /** The bank sent it back while we were away, and the network has given its event up: nothing else would ask again. */
    @Test
    void whatTheBankSentBackUnheardIsFoundByTheComparison() {
        var ada = person(5_000);
        var id = paid(ada, 500);
        NETWORK.settle(id, "returned");
        ledger(0, 0, 500);

        assertThat(check().body().required("unexplained").asLong()).isEqualTo(500);

        awaitStatus(id, "returned");
        assertThat(column(id, "learned_by")).isEqualTo("lookup");
        assertThat(WALLET.kinds(id)).containsExactly("cash_out_hold", "cash_out_paid", "cash_out_returned");
        assertThat(WALLET.place(ada.accountId())).isEqualTo(new Place(5_000, 0, 0));
        ledger(0, 0, 0);
        assertThat(check().body().required("agrees").asBoolean()).isTrue();
    }

    /** It asks until the network answers, like any other. */
    @Test
    void theQuestionIsKeptUntilItIsAnswered() {
        var ada = person(5_000);
        var id = paid(ada, 500);
        NETWORK.settle(id, "returned");
        NETWORK.on("find", id, unreached());
        int asked = questions(id);
        check();
        awaitQuestions(id, asked + 1);
        assertThat(column(id, "next_check_at")).isNotNull();
        NETWORK.reset();
        due(id);
        awaitStatus(id, "returned");
    }

    /** Only a person can explain it. Asked about once, and again when the network says something else. */
    @Test
    void aDifferenceThatStaysIsAskedAboutOnce() {
        var ada = person(5_000);
        var id = paid(ada, 500);
        NETWORK.settle(id, "failed");
        int asked = questions(id);
        check();
        awaitRest(id, asked + 1);
        for (int i = 0; i < 2; i++) {
            assertThat(check().body().required("unexplained").asLong()).isPositive();
            assertThat(column(id, "next_check_at")).isNull();
        }
        assertThat(questions(id)).isEqualTo(asked + 1);
        assertThat(status(id)).isEqualTo("paid");

        NETWORK.settle(id, "returned");
        check();
        awaitStatus(id, "returned");
    }

    @Test
    void whatAgreesIsNotAskedAbout() {
        var ada = person(5_000);
        var id = paid(ada, 500);
        int asked = questions(id);
        ledger(0, 0, 500);
        check();
        assertThat(column(id, "next_check_at")).isNull();
        assertThat(questions(id)).isEqualTo(asked);
    }

    /** The wallet wouldn't hold the money, so there is none on hold, though a person has to look at the cash-out. */
    @Test
    void aCashOutWithoutAHoldIsNotOnHold() {
        var ada = person(5_000);
        WALLET.on("cash_out_hold", ada.accountId(), refusal(404, "not-found"));
        assertThat(api.cashOut(ada, "c", 500).text("status")).isEqualTo("needs_person");

        var body = check().body();
        assertThat(body.at("/onHold/openCashOuts").asLong()).isZero();
        assertThat(body.required("agrees").asBoolean()).as("%s", body).isTrue();
        assertThat(differences(body)).as("and it is still listed").hasSize(1);
    }

    /** J8.3: a difference with a name is explained. */
    @Test
    void everyDifferenceHasAName() {
        var ada = person(5_000);
        var over = api.topUp(ada, "over", 1_000).text("id");
        NETWORK.of(over).amount = 1_100;
        NETWORK.settle(over, "succeeded");
        api.event("charge.succeeded", over);
        awaitStatus(over, "needs_person");
        var open = api.cashOut(ada, "open", 700).text("id");
        NETWORK.settle(open, "paid");                                                  // and no event came yet
        ledger(0, 700, 0);

        var body = check().body();
        assertThat(body.required("agrees").asBoolean()).as("%s", body).isTrue();
        assertThat(body.required("unexplained").asLong()).isZero();
        assertThat(differences(body)).containsExactlyInAnyOrder(over + " 1100/1000/0 needs_person",
                open + " 700/700/0 in_progress");
        assertThat(body.at("/onHold/openCashOuts").asLong()).isEqualTo(700);

        var waiting = api.get("operator", "/api/books/network").body().required("needsPerson");
        assertThat(waiting).hasSize(1);
        Contract.fits("Difference", waiting.get(0));
        assertThat(waiting.get(0).required("there").asLong()).isEqualTo(1_100);
        assertThat(waiting.get(0).required("reference").asString()).isEqualTo(over);
    }

    @Test
    void whatNobodyCanExplainIsCounted() {
        var ada = person(5_000);
        var credited = credited(ada, 1_000);
        NETWORK.settle(credited, "failed");                                            // it has changed its mind
        NETWORK.add("co_neverheardofit", 250, "paid");
        ledger(1_030, 5, 0);

        var body = check().body();
        assertThat(body.required("agrees").asBoolean()).isFalse();
        assertThat(differences(body)).containsExactlyInAnyOrder(credited + " 0/1000/1000 unexplained",
                "co_neverheardofit 250/0/0 unexplained");
        assertThat(body.required("unexplained").asLong()).isEqualTo(1_000 + 250 + 30);
        assertThat(body.at("/onHold/ledger").asLong()).isEqualTo(5);
    }

    /** Money moves while the books are read: only what differs twice, two seconds apart, is a difference. */
    @Test
    void whatWasOnlyOnItsWayIsNotUnexplained() {
        var ada = person(5_000);
        var id = credited(ada, 1_000);
        NETWORK.of(id).status = "processing";
        ledger(0, 0, 0);
        WALLET.on("totals", "", effect -> {
            var answer = effect.get();
            NETWORK.settle(id, "succeeded");
            ledger(1_000, 0, 0);
            return answer;
        });
        var body = check().body();
        assertThat(body.required("unexplained").asLong()).as("%s", body).isZero();
        assertThat(body.required("agrees").asBoolean()).isTrue();
        assertThat(WALLET.calls("totals", "")).isGreaterThanOrEqualTo(2);
    }

    @Test
    void oneAtATime() {
        try (var gate = NETWORK.stopBefore("all", "charges")) {
            var first = Together.start(1, i -> check());
            gate.awaitArrival();
            var second = check();
            assertThat(second.status()).isEqualTo(409);
            assertThat(second.text("code")).isEqualTo("check-running");
            gate.letGo();
            assertThat(Together.results(first).getFirst().status()).isEqualTo(200);
        }
        assertThat(check().status()).isEqualTo(200);
    }

    @Test
    void aCheckWhoseProcessDiedDoesNotBlockTheNext() {
        jdbc.sql("INSERT INTO network_checks (started_at) VALUES (now() - interval '2 minutes')").update();
        assertThat(check().status()).isEqualTo(200);
    }

    @Test
    void withoutTheNetworkOrTheWalletTheLastOneStays() {
        var last = check().body();
        NETWORK.on("all", "payouts", unreached());
        assertThat(check().text("code")).isEqualTo("network-unavailable");
        NETWORK.reset();
        WALLET.on("totals", "", unreached());
        assertThat(check().text("code")).isEqualTo("wallet-unavailable");
        WALLET.reset();
        assertThat(api.get("operator", "/api/books/network").body().required("check")).isEqualTo(last);
        assertThat(count("SELECT count(*) FROM network_checks")).isOne();
    }
}
