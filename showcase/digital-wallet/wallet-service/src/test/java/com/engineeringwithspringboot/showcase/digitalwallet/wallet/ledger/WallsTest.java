package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_GIVEN_BACK;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_HOLD;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_PAID;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.CASH_OUT_RETURNED;
import static com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger.Kind.TOP_UP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Postgres;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused.Code;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What the database refuses even if the code above it is wrong: the service's own user, writing by hand. */
class WallsTest extends LedgerTest {

    private static final String NOT_OWNER = "42501";
    private static final String CHECK = "23514";

    @Test
    void aMovementWithoutEntriesCannotBeCommitted() throws SQLException {
        var ada = person(1_000);
        assertThat(commit(movement(ada, person(), 100))).isEqualTo(CHECK);
    }

    @Test
    void entriesThatDoNotCancelOutCannotBeCommitted() throws SQLException {
        var ada = person(1_000);
        var ben = person();
        var sql = movement(ada, ben, 100);
        var id = sql.substring(sql.indexOf("mv_"), sql.indexOf("mv_") + 27);

        assertThat(commit(sql, entry(id, ada, -100), entry(id, ben, 99))).isEqualTo(CHECK);
        assertThat(commit(sql, entry(id, ada, -100))).as("half of it").isEqualTo(CHECK);
    }

    @Test
    void aFinishedMovementTakesNoMoreEntries() throws SQLException {
        var ada = person(1_000);
        var ben = person();
        var paid = pay(ada, ben, 100).movement().id();

        assertThat(commit(entry(paid, person(), 5))).isEqualTo(CHECK);
    }

    /** They cancel out, so the sum alone would let them through: history would say that other accounts took part. */
    @Test
    void norASetThatCancelsOut() throws SQLException {
        var ada = person(1_000);
        var paid = pay(ada, person(), 100).movement().id();

        assertThat(commit(entry(paid, person(), -5), entry(paid, person(), 5))).isEqualTo(CHECK);
        assertThat(commit(entry(paid, Account.FUNDING, -5), entry(paid, Account.PAID_OUT, 5))).isEqualTo(CHECK);
    }

    @Test
    void nobodyGoesBelowZeroButTheWalletsOwnAccountsMay() throws SQLException {
        var ada = person(1_000);

        assertThat(commit("UPDATE balances SET amount = -1 WHERE account_id = '" + ada.id() + "'")).isEqualTo(CHECK);
        assertThat(balance(Account.FUNDING)).isNegative();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE entries SET amount = amount * 2", "DELETE FROM entries", "TRUNCATE entries",
            "UPDATE movements SET amount = 1", "DELETE FROM movements", "TRUNCATE movements CASCADE",
            "ALTER TABLE entries DISABLE TRIGGER ALL", "DROP TABLE entries",
            "DELETE FROM balances", "DELETE FROM accounts", "SET ROLE wallet_owner",
            "CREATE TABLE mine (id int)"})
    void whatHasHappenedCannotBeChangedByTheService(String sql) throws SQLException {
        person(1_000);
        assertThat(commit(sql)).isEqualTo(NOT_OWNER);
    }

    /** Postgres answers such a GRANT with a warning only, so look at what it changed: nothing. */
    @Test
    void theServiceCannotGiveItselfTheRight() throws SQLException {
        person(1_000);
        assertThat(commit("GRANT UPDATE ON entries TO wallet", "UPDATE entries SET amount = amount * 2"))
                .isEqualTo(NOT_OWNER);
    }

    @Test
    void theServiceWorksAsAUserThatOwnsNothing() {
        assertThat(db.sql("SELECT current_user").query(String.class).single()).isEqualTo("wallet");
        assertThat(db.sql("""
                SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE n.nspname = 'public' AND pg_has_role('wallet', c.relowner, 'MEMBER')""").query(Long.class).single())
                .isZero();
    }

    @Test
    void noOtherServicesUserGetsIn() {
        for (var user : new String[] {"funding", "notification", "outside"}) {
            assertThat(catchThrowable(() -> Postgres.as(user, Postgres.PASSWORD, "wallet").close()))
                    .as(user).hasMessageContaining("permission denied for database");
        }
    }

    @Test
    void aCashOutEndsOnce() {
        var ada = person(5_000);
        outside(CASH_OUT_HOLD, ada, 2_000, "co_paid");
        outside(CASH_OUT_PAID, ada, 2_000, "co_paid");

        assertRefused(Code.MOVEMENT_RECORDED, () -> outside(CASH_OUT_GIVEN_BACK, ada, 2_000, "co_paid"));
        assertThat(outside(CASH_OUT_PAID, ada, 2_000, "co_paid").replayed()).isTrue();
        assertThat(balance(ada)).isEqualTo(3_000);
    }

    @Test
    void onlyWhatWasPaidComesBackFromTheBankAndOnce() {
        var ada = person(5_000);
        outside(CASH_OUT_HOLD, ada, 1_000, "co_back");
        assertRefused(Code.CASH_OUT_NOT_PAID, () -> outside(CASH_OUT_RETURNED, ada, 1_000, "co_back"));

        outside(CASH_OUT_PAID, ada, 1_000, "co_back");
        assertRefused(Code.CASH_OUT_NOT_PAID, () -> outside(CASH_OUT_RETURNED, ada, 1_001, "co_back"));
        assertRefused(Code.CASH_OUT_NOT_PAID, () -> outside(CASH_OUT_RETURNED, person(), 1_000, "co_back"));
        outside(CASH_OUT_RETURNED, ada, 1_000, "co_back");
        assertRefused(Code.MOVEMENT_RECORDED, () -> ledger.post(Posting.outside(CASH_OUT_RETURNED, ada, 1_000, "co_back",
                new IdempotencyKey(IdempotencyKey.FUNDING, key()))));
        assertThat(balance(ada)).isEqualTo(5_000);
    }

    @Test
    void whatIsNotOnHoldIsNeitherPaidNorGivenBack() {
        var ada = person(5_000);

        assertRefused(Code.CASH_OUT_NOT_HELD, () -> outside(CASH_OUT_GIVEN_BACK, ada, 1_000, "co_never"));
        assertRefused(Code.CASH_OUT_NOT_HELD, () -> outside(CASH_OUT_PAID, ada, 1_000, "co_never"));
        assertThat(balance(ada)).isEqualTo(5_000);
    }

    @Test
    void aTopUpIsCreditedOnceWhateverTheKey() {
        var ada = person();
        outside(TOP_UP, ada, 1_000, "tu_once");

        assertRefused(Code.MOVEMENT_RECORDED, () -> ledger.post(Posting.outside(TOP_UP, ada, 1_000, "tu_once",
                new IdempotencyKey(IdempotencyKey.FUNDING, key()))));
        assertThat(balance(ada)).isEqualTo(1_000);
    }

    private static String movement(Account from, Account to, long amount) {
        return """
                INSERT INTO movements (id, kind, from_account, to_account, owner_account, amount, key_owner,
                                       idempotency_key, request_hash)
                VALUES ('mv_%s', 'transfer', '%s', '%s', '%s', %d, 'by hand', '%s', '')""".formatted(
                UUID.randomUUID().toString().replace("-", "").substring(0, 24), from.id(), to.id(), to.id(), amount,
                UUID.randomUUID());
    }

    private static String entry(String movement, Account account, long amount) {
        return "INSERT INTO entries VALUES ('%s', '%s', 1, %d)".formatted(movement, account.id(), amount);
    }

    /** Runs them in one transaction as the service's user: the SQLSTATE it fails with, or "committed". */
    private static String commit(String... statements) throws SQLException {
        try (Connection wallet = Postgres.wallet(); var statement = wallet.createStatement()) {
            wallet.setAutoCommit(false);
            try {
                for (var sql : statements) {
                    statement.execute(sql);
                }
                // What a wall lets through is rolled back, so that one missing wall doesn't spoil the other tests.
                statement.execute("SET CONSTRAINTS ALL IMMEDIATE");
                return "let through";
            } catch (SQLException e) {
                return e.getSQLState();
            } finally {
                wallet.rollback();
            }
        }
    }
}
