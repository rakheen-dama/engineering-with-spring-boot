package com.engineeringwithspringboot.paymentsystem.reconciliation;

import com.engineeringwithspringboot.paymentsystem.reconciliation.Clients.Authorization;
import com.engineeringwithspringboot.paymentsystem.reconciliation.ledger.Ledger;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Episode 8: the day's settlement file, matched against our copy of the transactions. The file is the network's
 * authoritative record of what moved money, whatever we managed to record ourselves (a process can die between the
 * network's answer and our write, leaving a transaction {@code pending} with no event to trigger an inquiry).
 * Every line is also posted to the ledger as settled money (episode 10), discrepancies included: that is how a line
 * for a charge we never booked shows up as a negative balance in the clearing account.
 * <ul>
 *   <li>a line for a transaction of ours still open → payment-service records it succeeded;</li>
 *   <li>an open transaction of ours with no line, older than the cutoff minus the margin → failed (it never reached
 *       the network, or was reversed);</li>
 *   <li>anything else that disagrees is a discrepancy for a person: a charge we called failed, an approval we have
 *       no record of, a success the network doesn't list, a different amount.</li>
 * </ul>
 */
@Component
public class Settlement {

    private static final Logger log = LoggerFactory.getLogger(Settlement.class);

    public record Run(LocalDate date, int lines, int matched, int resolved, List<Discrepancy> discrepancies) {
    }

    public record Discrepancy(String reference, String kind, String ours, String theirs) {
    }

    record Ours(String id, long amount, String currency, String status) {
    }

    private final JdbcClient jdbc;
    private final Clients clients;
    private final ReconciliationProperties properties;
    private final Ledger ledger;

    Settlement(JdbcClient jdbc, Clients clients, ReconciliationProperties properties,
               Ledger ledger) {
        this.ledger = ledger;
        this.jdbc = jdbc;
        this.clients = clients;
        this.properties = properties;
    }

    public Run run(LocalDate date) {
        var file = clients.settlementFile(date);
        var from = date.atStartOfDay(ZoneOffset.UTC).toInstant();
        var covered = file.cutoff().minus(properties.settlement().margin());
        int matched = 0;
        int resolved = 0;
        var discrepancies = new ArrayList<Discrepancy>();
        var listed = new HashSet<String>();
        for (var line : file.lines()) {
            store(date, line);
            ledger.settled(line.reference(), line.merchant(), line.amount(), line.currency());   // episode 10
            listed.add(line.reference());
            var ours = ours(line.reference());
            if (ours == null) {
                discrepancies.add(new Discrepancy(line.reference(), "unknown_reference", null, describe(line)));
            } else if (ours.amount() != line.amount() || !ours.currency().equalsIgnoreCase(line.currency())) {
                discrepancies.add(new Discrepancy(line.reference(), "amount_mismatch",
                        ours.amount() + " " + ours.currency(), describe(line)));
            } else if ("succeeded".equals(ours.status())) {
                matched++;
            } else if ("failed".equals(ours.status())) {
                discrepancies.add(new Discrepancy(line.reference(), "charged_but_failed", ours.status(), describe(line)));
            } else if (settle(ours.id(), "succeeded", line.authCode(), null, discrepancies)) {
                resolved++;
            }
        }
        var unlisted = jdbc.sql("""
                SELECT id, amount, currency, status FROM transactions
                WHERE created_at >= ? AND created_at < ? AND status IN ('pending', 'unknown', 'succeeded')""")
                .params(Timestamp.from(from), Timestamp.from(covered)).query(Ours.class).list();
        for (var ours : unlisted) {
            if (listed.contains(ours.id())) {
                continue;
            }
            if ("succeeded".equals(ours.status())) {
                discrepancies.add(new Discrepancy(ours.id(), "missing_at_network", ours.status(), null));
            } else if (settle(ours.id(), "failed", null, "not_settled", discrepancies)) {
                resolved++;
            }
        }
        record(date, file, matched, resolved, discrepancies);
        log.info("settlement {}: {} lines, {} matched, {} resolved, {} discrepancies", date, file.lines().size(),
                matched, resolved, discrepancies.size());
        return new Run(date, file.lines().size(), matched, resolved, discrepancies);
    }

    /**
     * Has payment-service record {@code status}. False if it was settled meanwhile (an inquiry, or the charge itself);
     * if settled the other way, that disagreement goes into {@code conflicts}.
     */
    private boolean settle(String transactionId, String status, String authCode, String declineCode,
                           List<Discrepancy> conflicts) {
        try {
            clients.resolve(transactionId, status, authCode, declineCode, "settlement");
            return true;
        } catch (Clients.AlreadySettled e) {
            var ours = clients.status(transactionId);
            if (!ours.equals(status)) {
                conflicts.add(new Discrepancy(transactionId,
                        "succeeded".equals(status) ? "charged_but_failed" : "settled_differently", ours, status));
            }
            return false;
        }
    }

    private Ours ours(String reference) {
        return jdbc.sql("SELECT id, amount, currency, status FROM transactions WHERE id = ?").param(reference)
                .query(Ours.class).optional().orElse(null);
    }

    private void store(LocalDate date, Authorization line) {
        jdbc.sql("""
                INSERT INTO settlement_lines (settlement_date, reference, order_id, amount, currency, auth_code)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""")
                .params(date, line.reference(), line.order(), line.amount(), line.currency(), line.authCode()).update();
    }

    private void record(LocalDate date, Clients.SettlementFile file, int matched, int resolved, List<Discrepancy> found) {
        long runId = jdbc.sql("""
                INSERT INTO settlement_runs (settlement_date, cutoff, lines, matched, resolved, discrepancies)
                VALUES (?, ?, ?, ?, ?, ?) RETURNING id""")
                .params(date, Timestamp.from(file.cutoff()), file.lines().size(), matched, resolved, found.size())
                .query(Long.class).single();
        for (var d : found) {
            jdbc.sql("INSERT INTO discrepancies (run_id, reference, kind, ours, theirs) VALUES (?, ?, ?, ?, ?)")
                    .params(runId, d.reference(), d.kind(), d.ours(), d.theirs()).update();
        }
    }

    private static String describe(Authorization line) {
        return line.status() + " " + line.amount() + " " + line.currency();
    }
}
