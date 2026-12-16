package com.engineeringwithspringboot.digitalwallet.systemtests.ep02;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.digitalwallet.systemtests.support.SystemTest;
import org.junit.jupiter.api.Test;

/**
 * Episode 2: a transfer's debit and credit commit together or not at all. The service "crashes" between taking the
 * money from the payer and giving it to the payee (two-commits has such a moment; one transaction has none). However
 * the request ends, the two users hold what they held before between them, and the ledger adds up.
 */
abstract class PostingContract extends SystemTest {

    @Test
    void aCrashBetweenDebitAndCreditLosesNoMoney() {
        var alice = api.openAccount("alice");
        var bob = api.openAccount("bob");
        api.fund(alice, 5_000);

        seams.crash("BETWEEN_COMMITS");
        var response = api.transfer(alice, bob, 2_000);
        seams.disarm("BETWEEN_COMMITS");

        assertThat(api.balance(alice) + api.balance(bob))
                .as("alice + bob after the transfer (%s): alice %s, bob %s", response, api.balance(alice), api.balance(bob))
                .isEqualTo(5_000);
        books.assertLedgerAddsUp();
    }
}
