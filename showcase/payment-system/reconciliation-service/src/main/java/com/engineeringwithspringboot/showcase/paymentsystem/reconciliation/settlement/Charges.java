package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.time.LocalDate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Our copy of payment-service's charges, which the change stream keeps. It may be behind. */
@Component
class Charges {

    record Copy(String reference, long amount, String currency, String status, String traceparent) {
    }

    /** {@code authCode} and what was paid are from a stored line, if {@code listed}. */
    record Uncovered(String reference, String traceparent, boolean listed, String authCode, long paid, String paidIn) {
    }

    private final JdbcClient jdbc;

    Charges(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Copy> find(String reference) {
        return jdbc.sql("SELECT reference, amount, currency, status, traceparent FROM charges WHERE reference = ?")
                .param(reference).query(Copy.class).optional();
    }

    /**
     * The charges created in [from, to) that the file of {@code date} doesn't settle: not failed, and without a line in
     * it. Left out are those that succeeded and have a line in another day's file; one that is still open in spite of
     * such a line is {@code listed}.
     */
    List<Uncovered> uncovered(LocalDate date, Instant from, Instant to) {
        return jdbc.sql("""
                SELECT c.reference, c.traceparent, l.reference IS NOT NULL AS listed, l.auth_code,
                       coalesce(l.amount, 0) AS paid, l.currency AS paid_in
                FROM charges c
                LEFT JOIN LATERAL (SELECT reference, auth_code, amount, currency FROM settlement_lines WHERE reference = c.reference
                                   ORDER BY settlement_date DESC LIMIT 1) l ON true
                WHERE c.created_at >= :from AND c.created_at < :to AND c.status <> 'failed'
                  AND NOT (c.status = 'succeeded' AND l.reference IS NOT NULL)
                  AND NOT EXISTS (SELECT 1 FROM settlement_lines WHERE settlement_date = :date AND reference = c.reference)
                ORDER BY c.created_at, c.reference""")
                .param("from", Timestamp.from(from)).param("to", Timestamp.from(to)).param("date", date)
                .query(Uncovered.class).list();
    }
}
