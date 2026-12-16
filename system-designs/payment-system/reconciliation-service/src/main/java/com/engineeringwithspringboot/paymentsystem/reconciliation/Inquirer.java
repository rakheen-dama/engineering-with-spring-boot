package com.engineeringwithspringboot.paymentsystem.reconciliation;

import java.sql.Timestamp;
import java.time.InstantSource;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 7: asks the network what happened to each {@code unknown} transaction, and has payment-service record
 * the answer. Approved → succeeded; declined or reversed → failed; never received (404) → reversed first (so an
 * authorization still in flight is refused when it lands), then failed, so the customer may pay again. If
 * payment-service had settled it differently meanwhile, that is a discrepancy for a person. No answer → asked again
 * later, backing off, and given up (left for the settlement file and a person) after {@code max-attempts}.
 */
@Component
class Inquirer {

    private static final Logger log = LoggerFactory.getLogger(Inquirer.class);

    record Due(String transactionId, int attempts, String traceparent) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final Clients clients;
    private final TraceContexts traces;
    private final InstantSource clock;
    private final ReconciliationProperties.Inquiry settings;

    Inquirer(JdbcClient jdbc, TransactionTemplate transactions, Clients clients, TraceContexts traces,
             InstantSource clock, ReconciliationProperties properties) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clients = clients;
        this.traces = traces;
        this.clock = clock;
        this.settings = properties.inquiry();
    }

    @Scheduled(fixedDelayString = "${reconciliation.inquiry.interval}")
    void run() {
        List<Due> due = transactions.execute(s -> jdbc.sql("""
                SELECT transaction_id, attempts, traceparent FROM inquiries
                WHERE state = 'open' AND next_at <= ? ORDER BY next_at LIMIT 20""")
                .param(Timestamp.from(clock.instant())).query(Due.class).list());
        for (var inquiry : due) {
            try {
                traces.continueTrace(inquiry.traceparent(), "inquiry " + inquiry.transactionId(), () -> {
                    inquire(inquiry);
                    return null;
                });
            } catch (RuntimeException e) {     // even recording the retry failed (our database): the rest still run
                log.warn("inquiry {} not recorded, retried next run: {}", inquiry.transactionId(), e.toString());
            }
        }
    }

    /** One inquiry; anything that fails along the way, the conflict handling included, is retried with backoff. */
    private void inquire(Due inquiry) {
        var id = inquiry.transactionId();
        try {
            settle(id);
        } catch (RuntimeException e) {
            int attempts = inquiry.attempts() + 1;
            if (attempts >= settings.maxAttempts()) {
                log.warn("gave up on {} after {} inquiries: {}", id, attempts, e.toString());
                close(id, "gave_up", e.toString());
                return;
            }
            var wait = settings.backoff().multipliedBy(1L << Math.min(attempts - 1, 10));
            jdbc.sql("UPDATE inquiries SET attempts = ?, next_at = ?, result = ? WHERE transaction_id = ?")
                    .params(attempts, Timestamp.from(clock.instant().plus(wait)), e.toString(), id).update();
        }
    }

    /** Asks the network, has payment-service record its answer, and closes the inquiry. */
    private void settle(String id) {
        var found = clients.inquire(id);
        String verdict;
        String declineCode = null;
        String authCode = null;
        String result;
        if (found.isEmpty()) {
            clients.reverse(id);
            verdict = "failed";
            declineCode = "not_received";
            result = "not_received";
        } else if ("APPROVED".equals(found.get().status())) {
            verdict = "succeeded";
            authCode = found.get().authCode();
            result = "approved";
        } else {
            verdict = "failed";
            result = found.get().status().toLowerCase(java.util.Locale.ROOT);
            declineCode = found.get().declineCode() == null ? result : found.get().declineCode();
        }
        try {
            clients.resolve(id, verdict, authCode, declineCode, "inquiry");
            close(id, "resolved", result);
        } catch (Clients.AlreadySettled e) {
            var ours = clients.status(id);
            if (!ours.equals(verdict)) {
                jdbc.sql("INSERT INTO discrepancies (reference, kind, ours, theirs) VALUES (?, 'settled_differently', ?, ?)")
                        .params(id, ours, verdict).update();
            }
            close(id, "resolved", "already settled: " + ours);
        }
    }

    private void close(String transactionId, String state, String result) {
        jdbc.sql("UPDATE inquiries SET state = ?, result = ?, attempts = attempts + 1 WHERE transaction_id = ?")
                .params(state, result, transactionId).update();
    }
}
