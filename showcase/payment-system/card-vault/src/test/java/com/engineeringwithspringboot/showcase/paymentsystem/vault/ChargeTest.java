package com.engineeringwithspringboot.showcase.paymentsystem.vault;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.StubNetwork;
import com.engineeringwithspringboot.showcase.paymentsystem.vault.support.TestCards;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** A token is good for one charge, and the number is gone when that charge's network call has ended, however it ended. */
class ChargeTest extends VaultTest {

    @Autowired
    TransactionTemplate transactions;

    @Test
    void anApprovedChargeErasesTheNumberAndKeepsTheRest() {
        var number = TestCards.fresh();
        var token = token(number);
        var reference = reference();

        var answer = charge(token, reference);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().propertyNames()).containsExactlyInAnyOrder("status", "brand", "last4", "authCode",
                "declineCode", "cardErasedAfterMs");
        assertThat(answer.text("status")).isEqualTo("approved");
        assertThat(answer.text("brand")).isEqualTo("visa");
        assertThat(answer.text("authCode")).isEqualTo("123456");
        assertThat(answer.body().get("declineCode").isNull()).isTrue();
        assertThat(answer.body().get("cardErasedAfterMs").asLong()).isBetween(0L, 2_000L);
        assertThat(row(token)).isEqualTo(new Row(false, true, true, reference, number.substring(12)));
        assertThat(NETWORK.requests(reference)).singleElement().satisfies(sent -> {
            assertThat(sent.propertyNames()).containsExactlyInAnyOrder("reference", "order", "merchant", "pan",
                    "expMonth", "expYear", "amount", "currency");
            assertThat(sent.get("pan").asString()).isEqualTo(number);
            assertThat(sent.get("merchant").asString()).isEqualTo(MERCHANT);
        });
        assertThat(NETWORK.callerTokens()).containsOnly("test-token-vault-to-network");
    }

    @Test
    void aDeclinedChargeErasesTheNumber() {
        NETWORK.replies(StubNetwork.DECLINE);
        var token = token(TestCards.fresh());

        var answer = charge(token, reference());

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.text("status")).isEqualTo("declined");
        assertThat(answer.text("declineCode")).isEqualTo("card_declined");
        assertThat(row(token).hasNumber()).isFalse();
    }

    @Test
    void aChargeTheNetworkHadAlreadyReversedIsDeclined() {
        NETWORK.replies((exchange, request) -> StubNetwork.answer(exchange, 200,
                StubNetwork.authorization(request, "reversed", null, "reversed")));

        var answer = charge(token(TestCards.fresh()), reference());

        assertThat(answer.text("status")).isEqualTo("declined");
        assertThat(answer.text("declineCode")).isEqualTo("reversed");
    }

    @Test
    void noAnswerInTimeIsUnknownAndErasesTheNumber() {
        NETWORK.replies(StubNetwork.SILENCE);
        assertNoAnswer();
    }

    @Test
    void aBrokenConnectionIsUnknownAndNotRetried() {
        NETWORK.replies(StubNetwork.BREAK);
        assertNoAnswer();
    }

    @Test
    void anAnswerThatMakesNoSenseIsUnknown() {
        for (var reply : new String[] {"<html>", "{}", "{\"status\":\"maybe\"}", "null", "[]"}) {
            NETWORK.replies((exchange, request) -> StubNetwork.answer(exchange, 200, reply));
            assertNoAnswer();
        }
        NETWORK.replies((exchange, request) -> StubNetwork.answer(exchange, 500, StubNetwork.approval(request)));
        assertNoAnswer();
    }

    /** Every byte comes well within a timeout that is counted per read; the whole answer doesn't. */
    @Test
    void theDeadlineIsForTheWholeAnswerEvenAByteAtATime() {
        NETWORK.replies((exchange, request) -> {
            exchange.sendResponseHeaders(200, 0);
            try (var out = exchange.getResponseBody()) {
                for (var b : StubNetwork.approval(request).getBytes(StandardCharsets.UTF_8)) {
                    out.write(b);
                    out.flush();
                    Thread.sleep(25);                       // about 230 bytes: 6 s
                }
            }
        });
        var started = System.nanoTime();

        assertNoAnswer();

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
    }

    private void assertNoAnswer() {
        var number = TestCards.fresh();
        var token = token(number);
        var reference = reference();

        var answer = charge(token, reference);

        assertThat(answer.status()).isEqualTo(504);
        assertThat(answer.text("code")).isEqualTo("network-no-answer");
        assertThat(answer.text("brand")).isEqualTo("visa");
        assertThat(answer.text("last4")).isEqualTo(number.substring(12));
        assertThat(row(token).hasNumber()).isFalse();
        assertThat(NETWORK.requests(reference)).as("one request, no retry").hasSize(1);
    }

    /** The row is locked until several charges have seen the token unused and wait to mark it: then all go on at once. */
    @Test
    void aTokenUsedByManyAtOnceReachesTheNetworkOnce() throws Exception {
        var token = token(TestCards.fresh());
        var references = Stream.generate(VaultTest::reference).limit(4).toList();
        var answers = new ArrayList<Future<Answer>>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            transactions.executeWithoutResult(status -> {
                jdbc.sql("SELECT token FROM cards WHERE token = ? FOR UPDATE").param(token).query().singleRow();
                references.forEach(reference -> answers.add(executor.submit(() -> charge(token, reference))));
                Awaitility.await().atMost(Duration.ofSeconds(2)).until(() -> waitingForALock() == references.size());
            });
        }

        assertThat(references.stream().mapToInt(r -> NETWORK.requests(r).size()).sum())
                .as("authorizations sent to the network").isEqualTo(1);
        var won = references.stream().filter(r -> !NETWORK.requests(r).isEmpty()).findFirst().orElseThrow();
        assertThat(row(token).reference()).isEqualTo(won);
        for (int i = 0; i < references.size(); i++) {
            var answer = answers.get(i).get();
            assertThat(answer.status()).isEqualTo(references.get(i).equals(won) ? 200 : 422);
            if (answer.status() == 422) {
                assertThat(answer.text("code")).isEqualTo("token-unusable");
                assertThat(answer.text("reason")).isEqualTo("used");
            }
        }
    }

    /** Asked as the superuser on a connection of its own: the vault's pool is busy waiting. */
    private static int waitingForALock() throws Exception {
        try (var connection = POSTGRES.createConnection("");
             var rows = connection.createStatement().executeQuery(
                     "SELECT count(*) FROM pg_stat_activity WHERE datname = 'vault' AND wait_event_type = 'Lock'")) {
            rows.next();
            return rows.getInt(1);
        }
    }

    /** An amount is charged as sent or not at all: nothing is rounded, and the token isn't spent. */
    @ParameterizedTest
    @ValueSource(strings = {"109.9", "109.0", "1.5e1", "\"109\"", "0", "-1", "null", "99999999999999999999"})
    void anAmountThatIsNoWholeNumberNeverReachesTheNetwork(String amount) {
        var token = token("4242424242424242");
        var reference = reference();
        var refused = post("/internal/authorizations", PAYMENTS, null, "{\"reference\":\"" + reference + "\",\"order\":\"pi_x\","
                + "\"merchantId\":\"" + MERCHANT + "\",\"amount\":" + amount + ",\"currency\":\"usd\",\"token\":\"" + token + "\"}");

        assertThat(refused.status()).isEqualTo(400);
        assertThat(refused.text("code")).isEqualTo("invalid-request");
        assertThat(NETWORK.requests(reference)).isEmpty();
        assertThat(charge(token, reference).text("status")).isEqualTo("approved");
    }

    @Test
    void aTokenThatCantBeUsedNeverReachesTheNetwork() {
        var number = TestCards.fresh();
        var token = token(number);
        var reference = reference();

        var stranger = charge(token, reference, "m_000000000000000000000002");
        assertThat(stranger.status()).isEqualTo(422);
        assertThat(stranger.text("reason")).as("another merchant's is like none at all").isEqualTo("unknown");
        assertThat(stranger.body().path("last4").isString()).isFalse();
        assertThat(charge("tok_000000000000000000000000", reference).text("reason")).isEqualTo("unknown");
        assertThat(row(token).used()).as("a stranger's try spends nothing").isFalse();

        jdbc.sql("UPDATE cards SET created_at = now() - interval '15 minutes 1 second' WHERE token = ?").param(token).update();
        var late = charge(token, reference);
        assertThat(late.status()).isEqualTo(422);
        assertThat(late.text("reason")).isEqualTo("expired");
        assertThat(late.text("last4")).isEqualTo(number.substring(12));
        assertThat(NETWORK.requests(reference)).isEmpty();
    }

    /** The erase is refused by the database here; the approval must come back all the same, and the number must still go. */
    @Test
    void anAnswerIsNotLostWhenErasingFails() {
        var token = token(TestCards.fresh());
        jdbc.sql("CREATE FUNCTION refuse() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE 'no'; END $$").update();
        jdbc.sql("CREATE TRIGGER refuse BEFORE UPDATE ON cards FOR EACH ROW WHEN (NEW.erased_at IS NOT NULL AND NEW.token = '"
                + token + "') EXECUTE FUNCTION refuse()").update();
        try {
            var answer = charge(token, reference());
            assertThat(answer.status()).isEqualTo(200);
            assertThat(answer.text("status")).isEqualTo("approved");
            assertThat(answer.body().get("cardErasedAfterMs").isNull()).isTrue();
        } finally {
            jdbc.sql("DROP TRIGGER refuse ON cards").update();
            jdbc.sql("DROP FUNCTION refuse()").update();
        }
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> !row(token).hasNumber());
    }
}
