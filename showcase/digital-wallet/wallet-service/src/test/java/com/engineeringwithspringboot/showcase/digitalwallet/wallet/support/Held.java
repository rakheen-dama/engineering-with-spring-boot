package com.engineeringwithspringboot.showcase.digitalwallet.wallet.support;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;

/**
 * Holds movements of money at a chosen moment, from outside: a lock the test takes in psql's place. With
 * {@link #row} they stop before they have any lock of their own on that row, with {@link #outbox} after they have all
 * their locks and have written their entries, just before the event and the commit.
 */
public final class Held implements AutoCloseable {

    private final Connection holder;

    private Held(String lock) throws SQLException {
        holder = Postgres.admin();
        holder.setAutoCommit(false);
        try (var statement = holder.createStatement()) {
            statement.execute(lock);
        }
    }

    public static Held row(Account account) throws SQLException {
        return row(account.id());
    }

    /** Every row of it, if its balance is split. */
    public static Held row(String accountId) throws SQLException {
        return new Held("SELECT 1 FROM balances WHERE account_id = '" + accountId + "' FOR UPDATE");
    }

    public static Held outbox() throws SQLException {
        return new Held("LOCK TABLE outbox IN SHARE MODE");
    }

    /** Another request that has claimed this key and hasn't ended. */
    public static Held key(String owner, String key) throws SQLException {
        return new Held("""
                INSERT INTO movements (id, kind, from_account, to_account, owner_account, amount, key_owner,
                                       idempotency_key, request_hash)
                VALUES ('mv_held', 'transfer', 'a', 'b', 'b', 1, '%s', '%s', '')""".formatted(owner, key));
    }

    /** Until that many of the service's connections wait for a lock, of any kind. */
    public static void awaitWaiting(int count) {
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(10)).until(() -> waiting("") == count);
    }

    /** Connections of the service that wait for a lock on a row: another transaction has it. */
    public static int waitingForARow() throws SQLException {
        return waiting(" AND wait_event IN ('transactionid', 'tuple')");
    }

    private static int waiting(String which) throws SQLException {
        try (var admin = Postgres.admin(); var statement = admin.createStatement(); var rows = statement.executeQuery(
                "SELECT count(*) FROM pg_stat_activity WHERE usename = 'wallet' AND wait_event_type = 'Lock'" + which)) {
            rows.next();
            return rows.getInt(1);
        }
    }

    /** What an operating system does to a process that is killed: its connection is gone in the middle of its work. */
    public static void killWaiting() throws SQLException {
        try (var admin = Postgres.admin(); var statement = admin.createStatement()) {
            statement.execute("""
                    SELECT pg_terminate_backend(pid) FROM pg_stat_activity
                    WHERE usename = 'wallet' AND wait_event_type = 'Lock'""");
        }
    }

    /** Lets them go on. */
    public void release() throws SQLException {
        if (!holder.isClosed()) {
            holder.rollback();
            holder.close();
        }
    }

    @Override
    public void close() throws SQLException {
        release();
    }
}
