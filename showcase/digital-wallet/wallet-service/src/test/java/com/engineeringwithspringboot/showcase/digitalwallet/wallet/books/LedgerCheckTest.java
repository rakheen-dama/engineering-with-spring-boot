package com.engineeringwithspringboot.showcase.digitalwallet.wallet.books;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Api.Reply;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.ApiTest;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Postgres;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Together;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/** Does the ledger add up? The answer must be right while money moves, and say so when it can't be had. */
class LedgerCheckTest extends ApiTest {

    private static final String OPERATOR = "operator";

    @Autowired
    private LedgerChecks checks;
    @Autowired
    private JdbcOperations jdbc;
    @Autowired
    private JsonMapper json;
    @Autowired
    private PlatformTransactionManager transactions;
    @Autowired
    private DataSource dataSource;

    @Test
    void aCheckIsKeptAndShown() {
        person("Ada", 1_234);

        var checked = check();

        assertThat(checked.json().get("addsUp").asBoolean()).isTrue();
        assertThat(checked.number("/movements")).isEqualTo(db.sql("SELECT count(*) FROM movements").query(Long.class).single());
        assertThat(checked.json().get("accounts")).extracting(account -> account.get("name").asString())
                .containsExactly("Money from cards", "On hold for cash-outs", "Paid out to banks");
        assertThat(checked.number("/peopleHold") + checked.number("/accounts/0/balance") + checked.number("/accounts/1/balance")
                + checked.number("/accounts/2/balance")).isZero();
        assertThat(api.get("/api/books/ledger", OPERATOR).json().get("check")).isEqualTo(checked.json());
    }

    /** Somebody changed one balance by hand. Payments go on meanwhile, and none of them looks like a difference. */
    @Test
    void aPlantedDifferenceIsFoundWhileMoneyMoves() throws Exception {
        var ada = person("Ada", 100_000);
        var ben = person("Ben", 100_000);
        var shop = shop("Chloe's Café");
        var carol = person("Carol", 500);
        var stop = new AtomicBoolean();
        var paid = new AtomicInteger();
        var payments = Together.start(8, i -> {
            while (!stop.get()) {
                var answer = switch (i % 3) {
                    case 0 -> pay(ada, ben, 1);
                    case 1 -> pay(ben, ada, 1);
                    default -> pay(i % 2 == 0 ? ada : ben, shop, 1);
                };
                assertThat(answer.status()).as(answer.text()).isEqualTo(201);
                paid.incrementAndGet();
            }
            return null;
        });
        try {
            for (int i = 0; i < 10; i++) {
                assertThat(check().json().get("addsUp").asBoolean()).as("one moment, not several").isTrue();
            }
            var before = paid.get();

            Postgres.admin("UPDATE balances SET amount = amount + 7 WHERE account_id = '" + carol.account() + "'");
            var found = check();
            Postgres.admin("UPDATE balances SET amount = amount - 7 WHERE account_id = '" + carol.account() + "'");

            assertThat(found.json().get("addsUp").asBoolean()).isFalse();
            assertThat(found.json().get("differing").toString()).isEqualTo("{\"count\":1,\"ids\":[\"" + carol.account() + "\"]}");
            assertThat(found.number("/outOfBalance/count")).isZero();
            assertThat(found.number("/total")).isEqualTo(7);
            assertThat(paid.get()).as("payments went on").isGreaterThan(before);
            assertThat(check().json().get("addsUp").asBoolean()).isTrue();
        } finally {
            stop.set(true);
            Together.results(payments);
        }
    }

    /**
     * Every cent that comes in is one movement. Between two checks, as many cents as movements must have come in: one
     * figure read a moment later than the other would have some more.
     */
    @Test
    void allFiguresOfACheckAreOfTheSameMoment() {
        var people = IntStream.range(0, 8).mapToObj(i -> person("Somebody")).toList();
        var stop = new AtomicBoolean();
        var topUps = Together.start(8, i -> {
            while (!stop.get()) {
                topUp(people.get(i), 1);
            }
            return null;
        });
        try {
            var first = check();
            for (int i = 0; i < 30; i++) {
                var next = check();
                assertThat(next.number("/movements") - first.number("/movements")).as("movements, and cents that came in")
                        .isEqualTo(first.number("/accounts/0/balance") - next.number("/accounts/0/balance"));
            }
            assertThat(check().number("/movements")).as("top-ups went on").isGreaterThan(first.number("/movements") + 30);
        } finally {
            stop.set(true);
            Together.results(topUps);
        }
    }

    /** A movement without entries: the database's own wall had to be taken down to plant it. */
    @Test
    void aMovementOutOfBalanceIsFound() {
        Postgres.admin("ALTER TABLE movements DISABLE TRIGGER movement_adds_up", """
                INSERT INTO movements (id, kind, from_account, to_account, owner_account, amount, key_owner, idempotency_key,
                                       request_hash)
                VALUES ('mv_planted', 'transfer', 'a', 'b', 'b', 1, 'by hand', 'planted', '')""",
                "ALTER TABLE movements ENABLE TRIGGER movement_adds_up");
        Reply found;
        try {
            found = check();
        } finally {
            Postgres.admin("DELETE FROM movements WHERE id = 'mv_planted'");
        }
        assertThat(found.json().get("outOfBalance").toString()).isEqualTo("{\"count\":1,\"ids\":[\"mv_planted\"]}");
        assertThat(found.json().get("addsUp").asBoolean()).isFalse();
    }

    /** Longer than any request may take: past the connection's socket timeout (10 s), not only the statement's (3 s). */
    @Test
    void aLongCheckIsWaitedForAndOnlyOneRuns() throws Exception {
        try (var _ = new SlowCheck(11)) {
            var first = Together.start(1, i -> check());
            SlowCheck.awaitRunning();
            assertRefused(api.post("/api/books/ledger", OPERATOR, null, null), 409, "check-running");
            assertThat(Together.results(first).getFirst().json().get("addsUp").asBoolean()).isTrue();
        }
        for (int i = 0; i < 20; i++) {                         // whichever of the pool's it was
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement();
                 var timeout = statement.executeQuery("SHOW statement_timeout")) {
                assertThat(connection.getNetworkTimeout()).as("the pool's own again").isEqualTo(10_000);
                timeout.next();
                assertThat(timeout.getString(1)).isEqualTo("3s");
            }
        }
    }

    @Test
    void aCheckThatTakesTooLongEndsAsBusy() throws Exception {
        var impatient = new LedgerChecks(db, jdbc, json, transactions, new WalletProperties(null, null,
                new WalletProperties.LedgerCheck(null, null, Duration.ofSeconds(1), null)));
        try (var _ = new SlowCheck(30)) {
            var started = System.nanoTime();

            assertThat(DatabaseErrors.tooSlow(catchThrowable(impatient::run))).as("answered 503 busy").isTrue();

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
        }
        assertThat(checks.run().addsUp()).isTrue();
    }

    private Reply check() {
        var checked = api.post("/api/books/ledger", OPERATOR, null, null);
        assertThat(checked.status()).as(checked.text()).isEqualTo(200);
        return checked;
    }

    /** Makes the check's last statement take this long, in the place of a ledger too large for these tests. */
    private static final class SlowCheck implements AutoCloseable {

        SlowCheck(int seconds) {
            Postgres.admin("CREATE FUNCTION slow_check() RETURNS trigger LANGUAGE plpgsql AS "
                    + "$$ BEGIN PERFORM pg_sleep(" + seconds + "); RETURN NEW; END $$",
                    "CREATE TRIGGER slow_check BEFORE INSERT ON ledger_checks FOR EACH ROW EXECUTE FUNCTION slow_check()");
        }

        static void awaitRunning() {
            await().atMost(Duration.ofSeconds(5)).until(() -> {
                try (var admin = Postgres.admin(); var statement = admin.createStatement(); var rows = statement.executeQuery(
                        "SELECT count(*) FROM pg_stat_activity WHERE wait_event = 'PgSleep'")) {
                    rows.next();
                    return rows.getInt(1) == 1;
                }
            });
        }

        @Override
        public void close() {
            Postgres.admin("DROP TRIGGER slow_check ON ledger_checks", "DROP FUNCTION slow_check()");
        }
    }
}
