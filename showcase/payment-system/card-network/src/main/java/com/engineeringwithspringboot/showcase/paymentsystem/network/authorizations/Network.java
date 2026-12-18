package com.engineeringwithspringboot.showcase.paymentsystem.network.authorizations;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.zip.CRC32;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The network's records. A reference is decided once: sent again, it gets the first answer again, so a retry can't charge
 * twice. Two references are two charges, even for one order: that is how a customer ends up paying twice.
 */
@Repository
public class Network {

    public record Request(String reference, String order, String merchant, String pan, long amount, String currency) {

        @Override
        public String toString() {
            return "Request[" + reference + "]";
        }
    }

    public record SettlementLine(String reference, String order, String merchant, long amount, String currency,
                                 String authCode, Instant at) {
    }

    /** @param cutoff how far the file reaches: the end of its day, or now for a day not yet over */
    public record SettlementFile(LocalDate date, Instant cutoff, List<SettlementLine> lines) {
    }

    static final String COLUMNS =
            "reference, order_id AS \"order\", merchant, last4, amount, currency, status, auth_code, decline_code, at";

    private final JdbcClient jdbc;

    Network(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Authorization authorize(Request request) {
        var decline = declineCode(request.pan());
        jdbc.sql("""
                INSERT INTO authorizations (reference, order_id, merchant, last4, amount, currency, status, auth_code,
                                            decline_code, at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT (reference) DO NOTHING""")
                .params(request.reference(), request.order(), request.merchant(),
                        request.pan().substring(request.pan().length() - 4), request.amount(), request.currency(),
                        decline == null ? "approved" : "declined", decline == null ? authCode(request.reference()) : null,
                        decline, now().atOffset(ZoneOffset.UTC))
                .update();
        return find(request.reference()).orElseThrow();
    }

    public Optional<Authorization> find(String reference) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM authorizations WHERE reference = ?").param(reference)
                .query(Authorization.class).optional();
    }

    /**
     * Voids a reference. Empty when the network never received it; the reversal is kept then, so an authorization that
     * comes after it finds its reference taken and is refused. Whichever of the two comes first, no money moves.
     */
    public Optional<Authorization> reverse(String reference) {
        boolean neverReceived = jdbc.sql("""
                INSERT INTO authorizations (reference, status, decline_code, at) VALUES (?, 'reversed', 'reversed', ?)
                ON CONFLICT (reference) DO NOTHING""")
                .params(reference, now().atOffset(ZoneOffset.UTC)).update() == 1;
        if (neverReceived) {
            return Optional.empty();
        }
        jdbc.sql("""
                UPDATE authorizations SET status = 'reversed', decline_code = 'reversed'
                WHERE reference = ? AND status = 'approved'""").param(reference).update();
        return find(reference);
    }

    /** What the network pays for a UTC day: its approvals, as they will be settled. */
    public SettlementFile settlementFile(LocalDate date) {
        var from = date.atStartOfDay(ZoneOffset.UTC);
        var end = from.plusDays(1);
        var now = now().atOffset(ZoneOffset.UTC).toZonedDateTime();
        var cutoff = now.isBefore(end) ? now : end;
        var lines = jdbc.sql("""
                SELECT reference, order_id AS "order", merchant, coalesce(settlement_amount, amount) AS amount, currency,
                       auth_code, at
                FROM authorizations
                WHERE status = 'approved' AND settlement_included AND at >= ? AND at < ? ORDER BY at, reference""")
                .params(from.toOffsetDateTime(), cutoff.toOffsetDateTime()).query(SettlementLine.class).list();
        return new SettlementFile(date, cutoff.toInstant(), lines);
    }

    /** The issuer's decision, by the end of the number, as test cards work. */
    private static String declineCode(String pan) {
        if (pan.endsWith("0002")) {
            return "card_declined";
        }
        if (pan.endsWith("9995")) {
            return "insufficient_funds";
        }
        return luhn(pan) ? null : "invalid_number";
    }

    private static boolean luhn(String digits) {
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int digit = digits.charAt(digits.length() - 1 - i) - '0';
            if (i % 2 == 1) {
                digit = digit > 4 ? digit * 2 - 9 : digit * 2;
            }
            sum += digit;
        }
        return sum % 10 == 0;
    }

    /** Six digits from the reference: the same charge has the same code in every run. */
    private static String authCode(String reference) {
        var crc = new CRC32();
        crc.update(reference.getBytes(StandardCharsets.UTF_8));
        return String.format("%06d", crc.getValue() % 1_000_000);
    }

    /** As Postgres keeps it: in microseconds. */
    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
