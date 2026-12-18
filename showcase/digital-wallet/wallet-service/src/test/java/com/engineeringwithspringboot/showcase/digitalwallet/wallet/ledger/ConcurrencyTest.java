package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Held;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Postgres;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Together;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Many movements at once on the same accounts (the lesson's episodes 3, 4, 4b and 10). */
class ConcurrencyTest extends LedgerTest {

    @Test
    void theSameMoneyIsSpentOnce() throws Exception {
        var dan = person(5_000);
        var payees = List.of(person(), person());

        List<String> answers;
        try (var held = Held.row(dan)) {
            var requests = Together.start(2, i -> tryToPay(dan, payees.get(i), 5_000));
            Held.awaitWaiting(2);                       // both have begun, neither has seen the balance
            held.release();
            answers = Together.results(requests);
        }

        assertThat(answers).filteredOn("insufficient-funds"::equals).hasSize(1);
        assertThat(balance(dan)).isZero();
        assertThat(movements(dan)).isEqualTo(1);
    }

    @Test
    void aBurstSpendsWhatIsThereAndNoMore() {
        var dan = person(5_000);
        var ada = person();

        var answers = Together.run(20, i -> tryToPay(dan, ada, 1_000));

        assertThat(answers).filteredOn("insufficient-funds"::equals).hasSize(15);
        assertThat(balance(dan)).isZero();
        assertThat(balance(ada)).isEqualTo(5_000);
    }

    /** Whoever pays whom, both want the same row first: while they wait for it, neither holds the other one. */
    @Test
    void twoPeoplePayingEachOtherQueueForTheSameRow() throws Exception {
        var people = Stream.of(person(1_000), person(1_000)).sorted((a, b) -> a.id().compareTo(b.id())).toList();
        var first = people.get(0);
        var second = people.get(1);

        try (var held = Held.row(first)) {
            var requests = Together.start(2, i -> i == 0 ? pay(first, second, 100) : pay(second, first, 100));
            Held.awaitWaiting(2);
            try (var other = Postgres.admin(); var statement = other.createStatement(); var free = statement.executeQuery(
                    "SELECT 1 FROM balances WHERE account_id = '" + second.id() + "' FOR UPDATE SKIP LOCKED")) {
                assertThat(free.next()).as("nobody holds the second row while waiting for the first").isTrue();
            }
            held.release();
            Together.results(requests);
        }
        assertThat(balance(first)).isEqualTo(1_000);
        assertThat(balance(second)).isEqualTo(1_000);
    }

    @Test
    void backAndForthWithoutADeadlock() {
        var ada = person(10_000);
        var ben = person(10_000);
        var shop = shop();
        pay(ada, shop, 2_000);
        var before = deadlocks();

        Together.run(32, worker -> {
            for (int i = 0; i < 12; i++) {
                switch ((worker + i) % 4) {
                    case 0 -> pay(ada, ben, 10);
                    case 1 -> pay(ben, ada, 10);
                    case 2 -> pay(ben, shop, 10);
                    default -> pay(shop, ben, 10);      // locks all its parts, while others pay into them
                }
            }
            return null;
        });

        assertThat(deadlocks()).isEqualTo(before);
        assertThat(balance(ada)).isEqualTo(8_000);
        assertThat(balance(ben)).isEqualTo(10_000);
        assertThat(balance(shop)).isEqualTo(2_000);
    }

    /** Every one of them began before any ended. Postgres turns nobody away: each goes on from what the last one left. */
    @Test
    void tenPaymentsIntoOneAccountAllGoThrough() throws Exception {
        var ada = person();
        var payers = IntStream.range(0, 10).mapToObj(i -> person(1_000)).toList();

        try (var held = Held.row(ada)) {
            var requests = Together.start(10, i -> pay(payers.get(i), ada, 500));
            Held.awaitWaiting(10);
            held.release();
            Together.results(requests);
        }
        assertThat(balance(ada)).isEqualTo(5_000);
    }

    /** Eight customers pay the shop at once, each stopped when it has all its locks: not one waits for another's. */
    @Test
    void paymentsIntoAShopDoNotQueue() throws Exception {
        var shop = shop();
        var customers = IntStream.range(0, Account.SPLIT).mapToObj(i -> person(1_000)).toList();

        try (var held = Held.outbox()) {
            var requests = Together.start(Account.SPLIT, i -> pay(customers.get(i), shop, 500));
            Held.awaitWaiting(Account.SPLIT);
            assertThat(Held.waitingForARow()).isZero();
            held.release();
            Together.results(requests);
        }
        assertThat(balance(shop)).isEqualTo(Account.SPLIT * 500);
    }

    @Test
    void aShopCanSpendEverythingInOnePayment() {
        var shop = shop();
        var supplier = person();
        for (int i = 0; i < Account.SPLIT + 3; i++) {
            pay(person(1_000), shop, 1_000);
        }

        var paid = pay(shop, supplier, 11_000);

        assertThat(paid.entries()).as("one from each part, one into the supplier's").hasSize(Account.SPLIT + 1);
        assertThat(balance(shop)).isZero();
        assertThat(balance(supplier)).isEqualTo(11_000);
        assertThat(tryToPay(shop, supplier, 1)).isEqualTo("insufficient-funds");
    }

    private static long deadlocks() {
        try (var admin = Postgres.admin(); var statement = admin.createStatement()) {
            statement.execute("SELECT pg_stat_force_next_flush()");
            try (var rows = statement.executeQuery("SELECT deadlocks FROM pg_stat_database WHERE datname = 'wallet'")) {
                rows.next();
                return rows.getLong(1);
            }
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
