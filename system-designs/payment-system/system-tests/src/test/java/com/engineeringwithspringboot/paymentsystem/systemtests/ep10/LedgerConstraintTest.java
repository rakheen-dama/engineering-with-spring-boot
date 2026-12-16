package com.engineeringwithspringboot.paymentsystem.systemtests.ep10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Http;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.Service;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/**
 * Episode 10: the database itself keeps the ledger honest, whoever writes to it (a bug, an operator in psql): a
 * journal that doesn't balance is refused at commit, and an entry can't be changed or removed. And after any number
 * of payments, all entries together sum to zero.
 */
class LedgerConstraintTest extends SystemTest {

    @Test
    void aJournalThatDoesNotBalanceIsRefused() throws SQLException {
        try (var psql = system.connect(Service.RECONCILIATION)) {
            psql.setAutoCommit(false);
            try (var statement = psql.createStatement()) {
                statement.execute("INSERT INTO journals (id, kind, reference, merchant_id, currency) "
                        + "VALUES (900001, 'adjustment', 'tx_by_hand', 'm_x', 'usd')");
                statement.execute("INSERT INTO entries (journal_id, account, merchant_id, currency, reference, amount) "
                        + "VALUES (900001, 'merchant_payable', 'm_x', 'usd', 'tx_by_hand', -500)");
            }
            assertThatThrownBy(psql::commit).hasMessageContaining("does not balance");
        }
    }

    @Test
    void aJournalWithoutEntriesIsRefused() throws SQLException {
        try (var psql = system.connect(Service.RECONCILIATION)) {
            psql.setAutoCommit(false);
            try (var statement = psql.createStatement()) {
                statement.execute("INSERT INTO journals (id, kind, reference, merchant_id, currency) "
                        + "VALUES (900002, 'charge', 'tx_empty', 'm_x', 'usd')");
            }
            assertThatThrownBy(psql::commit).hasMessageContaining("has no entries");
        }
    }

    @Test
    void entriesCannotBeChangedOrRemoved() throws SQLException {
        var id = newIntent(800);
        api.charge(id, Cards.APPROVED).ok();
        org.awaitility.Awaitility.await().until(() -> api.balance("usd") > 0);
        try (var psql = system.connect(Service.RECONCILIATION); var statement = psql.createStatement()) {
            assertThatThrownBy(() -> statement.execute("UPDATE entries SET amount = amount * 2"))
                    .hasMessageContaining("append-only");
            assertThatThrownBy(() -> statement.execute("DELETE FROM entries"))
                    .hasMessageContaining("append-only");
        }
    }

    @Test
    void allEntriesSumToZero() {
        long before = api.balance("usd");
        for (int i = 0; i < 3; i++) {
            api.charge(newIntent(300 + i), Cards.APPROVED).ok();
        }
        org.awaitility.Awaitility.await().until(() -> api.balance("usd") == before + 903);
        var trial = Http.get(system.uri(Service.RECONCILIATION).resolve("/internal/ledger/trial-balance")).ok();
        assertThat(trial.path("total").asLong()).as("all entries: %s", trial).isZero();
        assertThat(trial.path("accounts").path("merchant_payable").asLong()).isNegative();
    }
}
