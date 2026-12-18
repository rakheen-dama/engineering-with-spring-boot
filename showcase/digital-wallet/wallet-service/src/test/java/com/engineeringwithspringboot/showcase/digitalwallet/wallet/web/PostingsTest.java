package com.engineeringwithspringboot.showcase.digitalwallet.wallet.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Api.Reply;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.ApiTest;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Together;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Top-ups and cash-outs, as funding-service posts them: every step once, and only in their order. */
class PostingsTest extends ApiTest {

    @Test
    void aCashOutHoldsTheMoneyThenPaysIt() {
        var ada = person("Ada", 5_000);
        var before = totals();
        var cashOut = reference("co_");

        assertThat(step("cash_out_hold", ada, 2_000, cashOut).status()).isEqualTo(201);
        assertThat(balance(ada)).isEqualTo(3_000);
        assertThat(onHold(ada)).isEqualTo(2_000);
        assertRefused(pay(ada, person("Ben"), 4_000), 422, "insufficient-funds");

        assertThat(step("cash_out_paid", ada, 2_000, cashOut).status()).isEqualTo(201);
        assertThat(balance(ada)).isEqualTo(3_000);
        assertThat(onHold(ada)).isZero();

        assertThat(step("cash_out_returned", ada, 2_000, cashOut).status()).isEqualTo(201);
        assertThat(balance(ada)).isEqualTo(5_000);
        assertThat(onHold(ada)).isZero();
        assertThat(totals()).as("as before: paid out and returned").isEqualTo(before);
    }

    @Test
    void whatTheBankRefusesIsGivenBack() {
        var ada = person("Ada", 5_000);
        var cashOut = reference("co_");
        step("cash_out_hold", ada, 1_000, cashOut);
        step("cash_out_hold", ada, 500, reference("co_"));

        assertThat(step("cash_out_given_back", ada, 1_000, cashOut).status()).isEqualTo(201);

        assertThat(balance(ada)).isEqualTo(4_500);
        assertThat(onHold(ada)).as("the other one").isEqualTo(500);
    }

    @Test
    void everyStepHappensOnce() {
        var ada = person("Ada", 5_000);
        var cashOut = reference("co_");
        for (var kind : List.of("cash_out_hold", "cash_out_paid", "cash_out_returned")) {
            var first = step(kind, ada, 1_000, cashOut);
            var repeat = step(kind, ada, 1_000, cashOut);
            var underAnotherKey = step(kind, ada.account(), 1_000, cashOut, key());

            assertThat(first.status()).isEqualTo(201);
            assertThat(repeat.status()).isEqualTo(200);
            assertThat(repeat.get("/movementId")).isEqualTo(first.get("/movementId"));
            assertThat(repeat.get("/occurredAt")).isEqualTo(first.get("/occurredAt"));
            assertThat(repeat.get("/facts/0/key")).isEqualTo("replayed");
            assertRefused(underAnotherKey, 409, "movement-recorded");
        }
        assertThat(balance(ada)).isEqualTo(5_000);
        assertThat(step("cash_out_hold", ada, 999, cashOut).get("/code")).isEqualTo("idempotency-key-reused");
    }

    /** For whoever heard "movement-recorded" and has to know which step it was. */
    @Test
    void whatIsRecordedCanBeAskedFor() {
        var ada = person("Ada", 5_000);
        var cashOut = reference("co_");
        assertThat(api.internal("/internal/postings?reference=" + cashOut).get("/items/0/kind")).isEmpty();
        var hold = step("cash_out_hold", ada, 1_000, cashOut);
        step("cash_out_paid", ada, 1_000, cashOut);

        var recorded = api.internal("/internal/postings?reference=" + cashOut);

        assertThat(recorded.status()).isEqualTo(200);
        assertThat(recorded.get("/items/0/kind")).isEqualTo("cash_out_hold");
        assertThat(recorded.get("/items/0/movementId")).isEqualTo(hold.get("/movementId"));
        assertThat(recorded.get("/items/0/accountId")).isEqualTo(ada.account());
        assertThat(recorded.number("/items/0/amount")).isEqualTo(1_000);
        assertThat(recorded.get("/items/1/kind")).isEqualTo("cash_out_paid");
        assertRefused(api.internal("/internal/postings?reference=acc_1"), 400, "invalid-request");
    }

    @Test
    void theStepsHaveAnOrder() {
        var ada = person("Ada", 5_000);
        var cashOut = reference("co_");

        assertRefused(step("cash_out_paid", ada, 1_000, cashOut), 409, "cash-out-not-held");
        assertRefused(step("cash_out_given_back", ada, 1_000, cashOut), 409, "cash-out-not-held");
        assertRefused(step("cash_out_returned", ada, 1_000, cashOut), 409, "cash-out-not-paid");
        step("cash_out_hold", ada, 1_000, cashOut);
        assertRefused(step("cash_out_returned", ada, 1_000, cashOut), 409, "cash-out-not-paid");
        assertRefused(step("cash_out_paid", ada, 1_001, cashOut), 409, "cash-out-not-held");
        assertRefused(step("cash_out_paid", person("Ben"), 1_000, cashOut), 409, "cash-out-not-held");
        assertThat(step("cash_out_given_back", ada, 1_000, cashOut).status()).as("a refusal leaves the key free").isEqualTo(201);
        assertRefused(step("cash_out_paid", ada, 1_000, cashOut), 409, "movement-recorded");
        assertRefused(step("cash_out_returned", ada, 1_000, cashOut), 409, "cash-out-not-paid");
        assertThat(balance(ada)).isEqualTo(5_000);
    }

    /** Two workers have learned two things about one cash-out. */
    @Test
    void paidAndGivenBackAtTheSameMomentIsOneOfThem() {
        var ada = person("Ada", 50_000);
        for (int round = 0; round < 10; round++) {
            var cashOut = reference("co_");
            step("cash_out_hold", ada, 100, cashOut);

            var answers = Together.run(4, i -> step(i % 2 == 0 ? "cash_out_paid" : "cash_out_given_back", ada.account(), 100,
                    cashOut, key()));

            assertThat(answers).extracting(Reply::status).containsExactlyInAnyOrder(201, 409, 409, 409);
            assertThat(answers).filteredOn(answer -> answer.status() == 409).extracting(answer -> answer.get("/code"))
                    .containsOnly("movement-recorded");
        }
        assertThat(onHold(ada)).isZero();
    }

    @Test
    void aHoldThatIsTooMuchIsRefusedWithTheBalance() {
        var ada = person("Ada", 700);

        var refused = step("cash_out_hold", ada, 701, reference("co_"));

        assertRefused(refused, 422, "insufficient-funds");
        assertThat(refused.number("/balance")).isEqualTo(700);
        assertThat(onHold(ada)).isZero();
    }

    /** {@code sys:funding} is an account too, but nobody's: a top-up of it would make money out of nothing. */
    @Test
    void theWalletsOwnAccountsAreNobodys() {
        for (var account : List.of("sys:funding", "sys:on-hold", "acc_0123456789abcdefABCDEFgh", "")) {
            var reference = reference("co_");
            assertRefused(step("cash_out_hold", account, 1, reference, "cash-out-hold:" + reference), 404, "not-found");
        }
    }

    @Test
    void fundingServiceLearnsAnAccountFromAUserId() {
        var ada = person("Ada");

        assertThat(ada.account()).startsWith("acc_");
        for (var nobody : List.of("usr_0123456789abcdefABCDEFgh", "operator", ada.handle(), ada.account())) {
            assertRefused(api.internal("/internal/accounts/" + nobody), 404, "not-found");
        }
    }

    @Test
    void theTotalsFollowEveryStep() {
        var ada = person("Ada");
        var before = totals();
        var cashOut = reference("co_");

        topUp(ada, 10_000);
        step("cash_out_hold", ada, 4_000, cashOut);
        assertThat(totals()).containsExactly(before.get(0) + 10_000, before.get(1) + 4_000, before.get(2));
        step("cash_out_paid", ada, 4_000, cashOut);
        assertThat(totals()).containsExactly(before.get(0) + 10_000, before.get(1), before.get(2) + 4_000);
    }

    private List<Long> totals() {
        var totals = api.internal("/internal/totals");
        return List.of(totals.number("/toppedUp"), totals.number("/onHold"), totals.number("/paidOut"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '~', value = {
            "{\"kind\":\"transfer\",\"accountId\":\"a\",\"amount\":1,\"reference\":\"co_0123456789abcdefABCDEFgh\"}|kind",
            "{\"kind\":\"top_up\",\"accountId\":\"a\",\"amount\":0,\"reference\":\"tu_0123456789abcdefABCDEFgh\"}|amount",
            "{\"kind\":\"top_up\",\"accountId\":\"a\",\"amount\":1,\"reference\":\"tu_1\"}|reference",
            "{\"kind\":\"top_up\",\"amount\":1,\"reference\":\"tu_0123456789abcdefABCDEFgh\"}|accountId"})
    void whatIsWrongIsNamed(String body, String field) {
        var refused = api.internal("/internal/postings", key(), body);

        assertRefused(refused, 400, "invalid-request");
        assertThat(refused.get("/errors/0/field")).isEqualTo(field);
        assertRefused(api.internal("/internal/postings", null, body), 400, "invalid-request");
    }
}
