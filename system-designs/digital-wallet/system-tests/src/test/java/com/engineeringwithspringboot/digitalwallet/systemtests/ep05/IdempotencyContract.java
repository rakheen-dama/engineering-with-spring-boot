package com.engineeringwithspringboot.digitalwallet.systemtests.ep05;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Concurrently;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemUnderTest;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Episode 5: a retried transfer moves the money once. A client whose reply was lost sends the same request with the
 * same Idempotency-Key; five copies arrive at once (all held after the first check, the gate); and a key reused for
 * a different transfer is refused, as Stripe refuses it. Every retry gets the original's answer, never a 5xx.
 */
abstract class IdempotencyContract extends SystemTest {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
    }

    @Test
    void aRetryAfterALostReplyMovesTheMoneyOnce() {
        var payer = api.openAccount("payer");
        var payee = api.openAccount("payee");
        api.fund(payer, 5_000);
        var key = UUID.randomUUID().toString();

        var first = api.transfer(payer, payee, 1_000, key);
        var retry = api.transfer(payer, payee, 1_000, key);

        assertThat(first.status()).as("%s", first).isEqualTo(201);
        assertThat(retry.status()).as("%s", retry).isEqualTo(200);
        assertThat(retry.json().path("transactionId").asString()).isEqualTo(first.json().path("transactionId").asString());
        assertThat(api.balance(payer)).isEqualTo(4_000);
        assertThat(api.balance(payee)).isEqualTo(1_000);
        books.assertLedgerAddsUp();
    }

    @Test
    void copiesArrivingTogetherMoveTheMoneyOnceAndNoneFails() {
        var payer = api.openAccount("payer");
        var payee = api.openAccount("payee");
        api.fund(payer, 5_000);
        var key = UUID.randomUUID().toString();

        seams.gate("AFTER_FIRST_STATEMENT", 5, Duration.ofSeconds(1));
        var responses = Concurrently.run(5, i -> api.transfer(payer, payee, 1_000, key));

        assertThat(responses).as("%s", responses).allMatch(r -> r.status() / 100 == 2);
        assertThat(responses.stream().map(r -> r.json().path("transactionId").asString()).distinct())
                .as("one transaction for one key").hasSize(1);
        assertThat(api.balance(payer)).isEqualTo(4_000);
        books.assertLedgerAddsUp();
    }

    @Test
    void aKeyReusedForADifferentTransferIsRefused() {
        var payer = api.openAccount("payer");
        var payee = api.openAccount("payee");
        api.fund(payer, 5_000);
        var key = UUID.randomUUID().toString();

        api.transfer(payer, payee, 1_000, key).ok();
        var different = api.transfer(payer, payee, 2_000, key);

        assertThat(different.status()).as("%s", different).isEqualTo(422);
        assertThat(different.json().path("error").path("type").asString()).isEqualTo("idempotency_key_reused");
        assertThat(api.balance(payer)).isEqualTo(4_000);
    }
}
