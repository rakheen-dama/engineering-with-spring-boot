package com.engineeringwithspringboot.digitalwallet.systemtests.ep03;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.Concurrently;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.Http;
import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Episode 3: the same money can't be spent twice. Two transfers of everything the payer has, held together just after
 * their balance check (the gate: what a double tap does by chance), and a burst of twenty that ask for four times
 * the balance. Exactly the balance leaves the payer, it never goes negative, and the ledger adds up.
 */
abstract class LockingContract extends SystemTest {

    @Test
    void twoSpendsOfTheSameMoneyLetOnlyOneThrough() {
        var payer = api.openAccount("payer");
        var first = api.openAccount("first");
        var second = api.openAccount("second");
        api.fund(payer, 5_000);

        seams.gate("AFTER_BALANCE_CHECK", 2, Duration.ofSeconds(1));
        var responses = Concurrently.run(2, i -> api.transfer(payer, i == 0 ? first : second, 5_000));

        assertThat(responses.stream().filter(r -> r.status() == 201).count())
                .as("transfers of the whole balance that went through: %s", responses).isEqualTo(1);
        assertThat(api.balance(payer)).isZero();
        assertThat(api.balance(first) + api.balance(second)).isEqualTo(5_000);
        books.assertLedgerAddsUp();
    }

    @Test
    void aBurstSpendsNoMoreThanTheBalance() {
        var payer = api.openAccount("payer");
        api.fund(payer, 5_000);
        var payees = new String[20];
        for (int i = 0; i < payees.length; i++) {
            payees[i] = api.openAccount("payee");
        }

        var responses = Concurrently.run(20, i -> api.transfer(payer, payees[i], 1_000));

        assertThat(responses.stream().filter(r -> r.status() == 201).count())
                .as("statuses: %s", responses.stream().map(Http.Response::status).toList()).isEqualTo(5);
        assertThat(api.balance(payer)).isZero();
        books.assertLedgerAddsUp();
    }
}
