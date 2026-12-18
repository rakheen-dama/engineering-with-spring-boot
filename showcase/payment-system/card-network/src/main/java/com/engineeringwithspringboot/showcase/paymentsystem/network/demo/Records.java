package com.engineeringwithspringboot.showcase.paymentsystem.network.demo;

import com.engineeringwithspringboot.showcase.paymentsystem.network.support.NotFound;
import com.engineeringwithspringboot.showcase.paymentsystem.network.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.network.support.Refused.Code;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The network's records as the demo shows them, with how each approval will be settled. */
@Repository
class Records {

    record Settlement(boolean included, Long amount) {
    }

    record NetworkRecord(String reference, String order, String merchant, String last4, Long amount, String currency,
                         String status, String authCode, String declineCode, Instant at, Settlement settlement) {
    }

    /** @param approvals approved and not reversed */
    record Page(long approvals, List<NetworkRecord> items) {
    }

    private static final int LATEST = 50;

    private final JdbcClient jdbc;

    Records(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Page latest() {
        var approvals = jdbc.sql("SELECT count(*) FROM authorizations WHERE status = 'approved'").query(Long.class).single();
        return new Page(approvals, jdbc.sql("SELECT * FROM authorizations ORDER BY at DESC, reference LIMIT " + LATEST)
                .query(Records::read).list());
    }

    Page ofOrder(String order) {
        var items = jdbc.sql("SELECT * FROM authorizations WHERE order_id = ? ORDER BY at DESC, reference").param(order)
                .query(Records::read).list();
        return new Page(items.stream().filter(r -> r.status().equals("approved")).count(), items);
    }

    NetworkRecord settleAs(String reference, Settlement settlement) {
        return jdbc.sql("""
                UPDATE authorizations SET settlement_included = ?, settlement_amount = ?
                WHERE reference = ? AND status = 'approved' RETURNING *""")
                .params(settlement.included(), settlement.amount(), reference).query(Records::read).optional()
                .orElseThrow(() -> refusal(reference));
    }

    private RuntimeException refusal(String reference) {
        return jdbc.sql("SELECT status FROM authorizations WHERE reference = ?").param(reference).query(String.class)
                .optional()
                .<RuntimeException>map(status -> new Refused(Code.AUTHORIZATION_NOT_SETTLING,
                        "only an approval is settled; this one is " + status))
                .orElseGet(() -> new NotFound("no such authorization"));
    }

    private static NetworkRecord read(ResultSet row, int number) throws SQLException {
        return new NetworkRecord(row.getString("reference"), row.getString("order_id"), row.getString("merchant"),
                row.getString("last4"), row.getObject("amount", Long.class), row.getString("currency"),
                row.getString("status"), row.getString("auth_code"), row.getString("decline_code"),
                row.getTimestamp("at").toInstant(),
                new Settlement(row.getBoolean("settlement_included"), row.getObject("settlement_amount", Long.class)));
    }
}
