package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Cursor;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.NotFound;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Page;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.Refused;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Locale;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where the network's records and ours disagree: one row per (reference, kind), which moves its last-seen time when it
 * is seen again, and closes itself when the network's file comes round. A person may review one, which moves no money.
 */
@Component
public class Discrepancies {

    public enum Kind {
        MISSING_AT_NETWORK, AMOUNT_MISMATCH, UNKNOWN_REFERENCE, CHARGED_BUT_FAILED, SETTLED_DIFFERENTLY;

        String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The charge it is about; for a reference we don't know, what the network's line says. */
    public record Subject(String reference, String paymentIntentId, String merchantId) {
    }

    /** One side's record. */
    public record Side(String status, long amount, String currency) {
    }

    public record Review(String note, String by, Instant at) {
    }

    public record View(String id, String reference, String paymentIntent, String merchantId, String kind, Side ours,
                       Side theirs, String state, Instant firstSeenAt, Instant lastSeenAt, Instant closedAt,
                       String closedBecause, Review review) {
    }

    private final JdbcClient jdbc;

    Discrepancies(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code ours} or {@code theirs} is null when that side has no record. One that had closed is open again. */
    public void seen(Subject subject, Kind kind, Side ours, Side theirs) {
        jdbc.sql("""
                INSERT INTO discrepancies (reference, kind, payment_intent_id, merchant_id, ours_status, ours_amount,
                                           ours_currency, theirs_status, theirs_amount, theirs_currency)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (reference, kind) DO UPDATE SET last_seen_at = now(), closed_at = NULL, closed_because = NULL,
                    ours_status = excluded.ours_status, ours_amount = excluded.ours_amount,
                    ours_currency = excluded.ours_currency, theirs_status = excluded.theirs_status,
                    theirs_amount = excluded.theirs_amount, theirs_currency = excluded.theirs_currency""")
                .params(subject.reference(), kind.key(), subject.paymentIntentId(), subject.merchantId(),
                        ours == null ? null : ours.status(), ours == null ? null : ours.amount(),
                        ours == null ? null : ours.currency(), theirs == null ? null : theirs.status(),
                        theirs == null ? null : theirs.amount(), theirs == null ? null : theirs.currency())
                .update();
    }

    void close(String reference, Kind kind, String because) {
        jdbc.sql("""
                UPDATE discrepancies SET closed_at = now(), closed_because = ?
                WHERE reference = ? AND kind = ? AND closed_at IS NULL""")
                .params(because, reference, kind.key()).update();
    }

    /** {@code open}: only the open or only the closed ones; null: all. */
    public Page<View> page(Boolean open, String cursor, int limit) {
        var rows = jdbc.sql("""
                SELECT * FROM discrepancies
                WHERE id < :before AND (cast(:open AS boolean) IS NULL OR (closed_at IS NULL) = :open)
                ORDER BY id DESC LIMIT :limit""")
                .param("before", Cursor.before("discrepancies", cursor)).param("open", open).param("limit", limit + 1)
                .query((rs, n) -> view(rs)).list();
        return Page.of(rows, limit, last -> Cursor.of("discrepancies", Long.parseLong(last.id())));
    }

    @Transactional
    public View review(long id, String note, String by) {
        var found = jdbc.sql("SELECT * FROM discrepancies WHERE id = ? FOR UPDATE").param(id)
                .query((rs, n) -> view(rs)).optional().orElseThrow(() -> new NotFound("no such discrepancy"));
        if (found.review() != null) {
            throw new Refused(Refused.Code.DISCREPANCY_REVIEWED, "this discrepancy has been reviewed already");
        }
        if (found.closedAt() != null) {
            throw new Refused(Refused.Code.DISCREPANCY_CLOSED, "this discrepancy has closed by itself");
        }
        return jdbc.sql("""
                UPDATE discrepancies SET review_note = ?, reviewed_by = ?, reviewed_at = now() WHERE id = ? RETURNING *""")
                .params(note, by, id).query((rs, n) -> view(rs)).single();
    }

    private static View view(ResultSet rs) throws SQLException {
        var closedAt = time(rs, "closed_at");
        return new View(rs.getString("id"), rs.getString("reference"), rs.getString("payment_intent_id"),
                rs.getString("merchant_id"), rs.getString("kind"), side(rs, "ours"), side(rs, "theirs"),
                closedAt == null ? "open" : "closed", time(rs, "first_seen_at"), time(rs, "last_seen_at"), closedAt,
                rs.getString("closed_because"), rs.getString("reviewed_by") == null ? null
                        : new Review(rs.getString("review_note"), rs.getString("reviewed_by"), time(rs, "reviewed_at")));
    }

    private static Side side(ResultSet rs, String whose) throws SQLException {
        var status = rs.getString(whose + "_status");
        return status == null ? null : new Side(status, rs.getLong(whose + "_amount"), rs.getString(whose + "_currency"));
    }

    private static Instant time(ResultSet rs, String column) throws SQLException {
        var at = rs.getTimestamp(column);
        return at == null ? null : at.toInstant();
    }
}
