package com.engineeringwithspringboot.showcase.digitalwallet.wallet.books;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.books.LedgerCheck.Found;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.books.LedgerCheck.OwnAccount;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.books.LedgerCheck.Result;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused.Code;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Optional;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Does the ledger add up? Reads every entry in one snapshot (repeatable read), so that money moving meanwhile is either
 * in all of it or in none. One check at a time, whichever instance runs it, and what it finds is kept.
 * <p>
 * It may take longer than any request: its transaction has a time limit of its own, for all its statements together,
 * and so has the connection, which would otherwise give the database up after its socket timeout.
 */
@Component
public class LedgerChecks {

    private static final String COLUMNS = "SELECT id, started_at, finished_at, result FROM ledger_checks ";

    private final JdbcClient db;
    private final JdbcOperations jdbc;
    private final JsonMapper json;
    private final TransactionTemplate snapshot;
    private final Duration timeout;

    LedgerChecks(JdbcClient db, JdbcOperations jdbc, JsonMapper json, PlatformTransactionManager transactions,
                 WalletProperties properties) {
        this.db = db;
        this.jdbc = jdbc;
        this.json = json;
        this.snapshot = new TransactionTemplate(transactions);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.timeout = properties.ledgerCheck().timeout();
    }

    public Optional<LedgerCheck> last() {
        return db.sql(COLUMNS + "ORDER BY id DESC LIMIT 1").query(this::read).optional();
    }

    /** @throws Refused when another one is under way */
    public LedgerCheck run() {
        return snapshot.execute(status -> check(System.nanoTime() + timeout.toNanos()));
    }

    private LedgerCheck check(long deadline) {
        if (!db.sql("SELECT pg_try_advisory_xact_lock(hashtext('wallet-ledger-check'))").query(Boolean.class).single()) {
            throw new Refused(Code.CHECK_RUNNING, "the ledger is being checked already");
        }
        patientConnection();

        limit(deadline);
        var outOfBalance = found("""
                SELECT m.id FROM movements m LEFT JOIN entries e ON e.movement_id = m.id
                GROUP BY m.id HAVING sum(e.amount) IS DISTINCT FROM 0""");
        limit(deadline);
        var differing = found("""
                SELECT DISTINCT b.account_id AS id FROM balances b
                LEFT JOIN (SELECT account_id, part, sum(amount) AS total FROM entries GROUP BY account_id, part) e
                       ON e.account_id = b.account_id AND e.part = b.part
                WHERE b.amount <> coalesce(e.total, 0)""");
        limit(deadline);
        var movements = db.sql("SELECT count(*) FROM movements").query(Long.class).single();
        limit(deadline);
        var accounts = db.sql("""
                SELECT a.name, sum(b.amount)::bigint AS balance FROM accounts a JOIN balances b ON b.account_id = a.id
                WHERE a.kind = 'wallet' GROUP BY a.id ORDER BY a.id""").query(OwnAccount.class).list();
        long total = db.sql("SELECT sum(amount)::bigint FROM balances").query(Long.class).single();
        var walletHas = accounts.stream().mapToLong(OwnAccount::balance).sum();

        var addsUp = outOfBalance.count() == 0 && differing.count() == 0 && total == 0;
        limit(deadline);
        return db.sql("""
                INSERT INTO ledger_checks (started_at, finished_at, adds_up, result)
                VALUES (now(), clock_timestamp(), :addsUp, :result::jsonb)
                RETURNING id, started_at, finished_at, result""")
                .param("addsUp", addsUp)
                .param("result", json.writeValueAsString(new Result(addsUp, movements, outOfBalance, differing, total,
                        accounts, total - walletHas)))
                .query(this::read).single();
    }

    /** Waits for an answer a little longer than the database works on it. The pool puts its own limit back afterwards. */
    private void patientConnection() {
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            connection.setNetworkTimeout(Runnable::run, (int) timeout.plusSeconds(2).toMillis());
            return null;
        });
    }

    /** The next statement may take what is left of the time, until the transaction ends. */
    private void limit(long deadline) {
        var left = Math.max(1, Duration.ofNanos(deadline - System.nanoTime()).toMillis());     // 0 would be no limit
        db.sql("SELECT set_config('statement_timeout', :left, true)").param("left", String.valueOf(left))
                .query(String.class).single();
    }

    private Found found(String ids) {
        return db.sql("WITH bad AS MATERIALIZED (" + ids + ") "
                + "SELECT (SELECT count(*) FROM bad) AS count, ARRAY(SELECT id FROM bad ORDER BY id LIMIT 100) AS ids")
                .query((row, number) -> new Found(row.getLong("count"),
                        Arrays.asList((String[]) row.getArray("ids").getArray()))).single();
    }

    private LedgerCheck read(ResultSet row, int number) throws SQLException {
        return LedgerCheck.of(row.getLong("id"), row.getObject("started_at", OffsetDateTime.class).toInstant(),
                row.getObject("finished_at", OffsetDateTime.class).toInstant(),
                json.readValue(row.getString("result"), Result.class));
    }
}
