package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.IntegrationTest;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.transaction.support.TransactionTemplate;

/** What Postgres itself guarantees about the books, whatever the code does. */
class LedgerTest extends IntegrationTest {

    @Autowired
    Ledger ledger;
    @Autowired
    TransactionTemplate transactions;

    @Test
    void postgresRefusesAJournalThatDoesNotBalance() {
        var reference = id("tx_");
        assertThatThrownBy(() -> transactions.executeWithoutResult(t -> {
            long journal = journal(reference);
            entry(journal, reference, "network_receivable", 1300);
            entry(journal, reference, "merchant_payable", -1250);
        })).rootCause().hasMessageContaining("does not balance");
        assertThat(count("SELECT count(*) FROM journals WHERE reference = ?", reference)).isZero();
        assertThat(count("SELECT count(*) FROM entries WHERE reference = ?", reference)).isZero();
    }

    @Test
    void postgresRefusesAJournalWithoutEntries() {
        var reference = id("tx_");
        assertThatThrownBy(() -> transactions.executeWithoutResult(t -> journal(reference)))
                .rootCause().hasMessageContaining("has no entries");
        assertThat(count("SELECT count(*) FROM journals WHERE reference = ?", reference)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"UPDATE entries SET amount = amount", "DELETE FROM entries", "TRUNCATE entries",
            "UPDATE history SET status = 'x'", "DELETE FROM history", "DELETE FROM journals"})
    void theServicesOwnUserHasNoRightToChangeThePast(String sql) {
        assertThatThrownBy(() -> jdbc.sql(sql).update()).satisfies(e ->
                assertThat(((SQLException) NestedExceptionUtils.getMostSpecificCause(e)).getSQLState()).isEqualTo("42501"));
    }

    @Test
    void aJournalCanNotBeChangedEither() {
        ledger.charged(id("tx_"), "m_x", 100, "usd");
        assertThatThrownBy(() -> jdbc.sql("UPDATE journals SET kind = kind").update())
                .rootCause().hasMessageContaining("append-only");
    }

    @Test
    void theSameEventPostedByManyAtOnceIsOneJournal() throws Exception {
        var reference = id("tx_");
        var go = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 8; i++) {
                workers.submit(() -> {
                    go.await();
                    ledger.charged(reference, "m_many", 1100, "usd");
                    return null;
                });
            }
            go.countDown();
        }
        assertThat(count("SELECT count(*) FROM journals WHERE reference = ?", reference)).isOne();
        assertThat(count("SELECT count(*) FROM entries WHERE reference = ?", reference)).isEqualTo(2);
    }

    private long journal(String reference) {
        return jdbc.sql("INSERT INTO journals (kind, reference, currency) VALUES ('charge', ?, 'usd') RETURNING id")
                .param(reference).query(Long.class).single();
    }

    private void entry(long journal, String reference, String account, long amount) {
        jdbc.sql("INSERT INTO entries (journal_id, account, reference, currency, amount) VALUES (?, ?, ?, 'usd', ?)")
                .params(journal, account, reference, amount).update();
    }
}
