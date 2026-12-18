package com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.CrowdRun.Kind;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.CrowdRun.Ledger;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.CrowdRun.State;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.CrowdRun.Told;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd.Run.Snapshot;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.Refused.Code;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The crowd's runs, the newest ten. The table lets one run be unfinished at a time. */
@Component
class Runs {

    private static final int KEPT = 10;

    private final JdbcClient db;

    Runs(JdbcClient db) {
        this.db = db;
    }

    static Refused busy() {
        return new Refused(Code.CROWD_BUSY, "a run is under way; wait for it to finish");
    }

    boolean oneIsUnderWay() {
        return db.sql("SELECT EXISTS (SELECT 1 FROM crowd_runs WHERE ended_at IS NULL)").query(Boolean.class).single();
    }

    @Transactional
    public void add(CrowdRun run) {
        try {
            db.sql("""
                    INSERT INTO crowd_runs (id, kind, state, shop, people, started_at)
                    VALUES (:id, :kind, :state, :shop, string_to_array(:people, ','), :at)""")
                    .param("id", run.id()).param("kind", run.kind().text()).param("state", run.state().text())
                    .param("shop", run.shop()).param("people", String.join(",", run.people()))      // handles have no comma
                    .param("at", time(run.startedAt())).update();
        } catch (DuplicateKeyException e) {
            throw busy();
        }
        db.sql("""
                DELETE FROM crowd_runs WHERE ended_at IS NOT NULL
                    AND seq NOT IN (SELECT seq FROM crowd_runs ORDER BY seq DESC LIMIT :kept)""")
                .param("kept", KEPT).update();
    }

    void save(Snapshot snapshot) {
        var run = snapshot.run();
        var told = run.told();
        db.sql("""
                UPDATE crowd_runs SET state = :state, first_payment_at = :first, ended_at = :ended, error = :error,
                    payments = :payments, paid = :paid, paid_amount = :paidAmount, repeated = :repeated,
                    refused = :refused, failed = :failed, given_up = :givenUp, retries = :retries,
                    balance_before = :before, received = :received, ledger_final = :final
                WHERE id = :id""")
                .param("state", run.state().text()).param("first", time(run.firstPaymentAt()))
                .param("ended", time(run.endedAt())).param("error", run.error()).param("payments", told.payments())
                .param("paid", told.paid()).param("paidAmount", told.paidAmount()).param("repeated", told.repeated())
                .param("refused", told.refused()).param("failed", told.failed()).param("givenUp", told.givenUp())
                .param("retries", told.retries()).param("before", snapshot.balanceBefore())
                .param("received", run.ledger() == null ? 0 : run.ledger().received())
                .param("final", snapshot.ledgerFinal()).param("id", run.id()).update();
    }

    void saveLedger(String id, long received) {
        db.sql("UPDATE crowd_runs SET received = :received, ledger_final = true WHERE id = :id AND ended_at IS NOT NULL")
                .param("received", received).param("id", id).update();
    }

    /** Nobody plays them any more. */
    int abandon(String why) {
        return db.sql("UPDATE crowd_runs SET state = 'failed', error = :why, ended_at = now() WHERE ended_at IS NULL")
                .param("why", why).update();
    }

    List<Snapshot> latest() {
        return db.sql("SELECT * FROM crowd_runs ORDER BY seq DESC LIMIT " + KEPT).query(Runs::row).list();
    }

    Optional<Snapshot> find(String id) {
        return db.sql("SELECT * FROM crowd_runs WHERE id = :id").param("id", id).query(Runs::row).optional();
    }

    private static Snapshot row(ResultSet row, int number) throws SQLException {
        var kind = Kind.valueOf(row.getString("kind").toUpperCase());
        int payments = row.getInt("payments");
        int paid = row.getInt("paid");
        int refused = row.getInt("refused");
        int failed = row.getInt("failed");
        int givenUp = row.getInt("given_up");
        var told = new Told(payments, paid, row.getLong("paid_amount"), row.getInt("repeated"), refused, failed,
                payments - paid - refused - failed - givenUp, givenUp, row.getInt("retries"));
        var first = row.getTimestamp("first_payment_at");
        var run = new CrowdRun(row.getString("id"), kind, State.valueOf(row.getString("state").toUpperCase()),
                row.getString("shop"), List.of((String[]) row.getArray("people").getArray()),
                row.getTimestamp("started_at").toInstant(), instant(first), instant(row.getTimestamp("ended_at")),
                row.getString("error"), told,
                first == null ? null : Ledger.of(kind, row.getLong("received"), told.paidAmount()));
        return new Snapshot(run, row.getObject("balance_before", Long.class), row.getBoolean("ledger_final"));
    }

    private static Instant instant(Timestamp time) {
        return time == null ? null : time.toInstant();
    }

    private static OffsetDateTime time(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
