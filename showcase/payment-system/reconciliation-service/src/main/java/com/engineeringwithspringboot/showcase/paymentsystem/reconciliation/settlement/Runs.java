package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Cursor;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Page;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Refused;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The {@code settlement_runs} table. Its running row is the claim on a date: a unique index allows one, whichever
 * instance started it. A run says that it is alive as it works; one that hasn't for two minutes has lost its process.
 */
@Component
public class Runs {

    public record Run(String id, LocalDate date, String state, String startedBy, Instant startedAt, Instant finishedAt,
                      Instant cutoff, Integer lines, Integer matched, Integer resolved, Integer discrepancies,
                      String error) {
    }

    /** The run was declared dead meanwhile, and another one may have its date. */
    static class Lost extends RuntimeException {
        Lost() {
            super("the run is no longer this process's", null, false, false);
        }
    }

    private static final String COLUMNS = " id::text AS id, settlement_date AS date, state, started_by, started_at, "
            + "finished_at, cutoff, lines, matched, resolved, discrepancies, error ";

    private final JdbcClient jdbc;

    Runs(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Run start(LocalDate date, String by) {
        closeInterrupted();
        for (int tries = 0; ; tries++) {
            var started = jdbc.sql("INSERT INTO settlement_runs (settlement_date, started_by) VALUES (?, ?) "
                    + "ON CONFLICT (settlement_date) WHERE state = 'running' DO NOTHING RETURNING" + COLUMNS)
                    .params(date, by).query(Run.class).optional();
            if (started.isPresent()) {
                return started.get();
            }
            var running = jdbc.sql("SELECT id FROM settlement_runs WHERE settlement_date = ? AND state = 'running'")
                    .param(date).query(Long.class).optional();
            if (running.isPresent() || tries == 3) {         // none: it has just ended, so try again
                throw new Refused(Refused.Code.SETTLEMENT_RUNNING, "the file of " + date + " is being processed already")
                        .with("runId", running.map(String::valueOf).orElse(null));
            }
        }
    }

    public int closeInterrupted() {
        return jdbc.sql("""
                UPDATE settlement_runs SET state = 'failed', error = 'interrupted', finished_at = now()
                WHERE state = 'running' AND alive_at < now() - interval '2 minutes'""").update();
    }

    void alive(Run run) {
        if (jdbc.sql("UPDATE settlement_runs SET alive_at = now() WHERE id = ? AND state = 'running'")
                .param(Long.parseLong(run.id())).update() == 0) {
            throw new Lost();
        }
    }

    void done(Run run, Instant cutoff, int lines, int matched, int resolved, int discrepancies) {
        jdbc.sql("""
                UPDATE settlement_runs SET state = 'done', finished_at = now(), cutoff = ?, lines = ?, matched = ?,
                    resolved = ?, discrepancies = ?
                WHERE id = ? AND state = 'running'""")
                .params(Timestamp.from(cutoff), lines, matched, resolved, discrepancies, Long.parseLong(run.id())).update();
    }

    void failed(Run run, String error) {
        jdbc.sql("UPDATE settlement_runs SET state = 'failed', finished_at = now(), error = ? WHERE id = ? AND state = 'running'")
                .params(error, Long.parseLong(run.id())).update();
    }

    /** Whether the complete file of a day was processed: by a run that began after the day had ended. */
    boolean completed(LocalDate date) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM settlement_runs
                               WHERE settlement_date = ? AND state = 'done' AND started_at >= ?)""")
                .params(date, Timestamp.from(date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()))
                .query(Boolean.class).single();
    }

    public Page<Run> page(String cursor, int limit) {
        var rows = jdbc.sql("SELECT" + COLUMNS + "FROM settlement_runs WHERE id < ? ORDER BY settlement_runs.id DESC LIMIT ?")
                .params(Cursor.before("settlement-runs", cursor), limit + 1).query(Run.class).list();
        return Page.of(rows, limit, last -> Cursor.of("settlement-runs", Long.parseLong(last.id())));
    }
}
