package com.engineeringwithspringboot.paymentsystem.reconciliation;

import com.engineeringwithspringboot.paymentsystem.reconciliation.ledger.Ledger;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.InstantSource;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads payment-service's change stream. Each change, in one database transaction: appended to the history, copied
 * into our transactions (newest WAL position wins), and, for a transaction that became {@code unknown}, an inquiry
 * opened, and for one that became {@code succeeded}, the charge posted to the ledger (episode 10). Every write but the
 * ❌ ledger's is idempotent, so a change delivered again (after a crash before the offset commit) is harmless.
 */
@Component
class StreamListener {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final InstantSource clock;
    private final ReconciliationProperties properties;
    private final Ledger ledger;

    StreamListener(JdbcClient jdbc, JsonMapper json, InstantSource clock, ReconciliationProperties properties,
                   Ledger ledger) {
        this.ledger = ledger;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.properties = properties;
    }

    @KafkaListener(topics = {"${reconciliation.topics.intents}", "${reconciliation.topics.transactions}"},
            groupId = "${reconciliation.group}")
    @Transactional
    void onChange(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            return;                                   // a tombstone after a delete: nothing more to record
        }
        var change = Change.of(json.readTree(record.value()));
        var isIntent = "payment_intents".equals(change.table());
        var intentId = isIntent ? change.text("id") : change.text("payment_intent_id");
        jdbc.sql("""
                INSERT INTO history (payment_intent_id, merchant_id, entity, entity_id, op, status, lsn, committed_at, after)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                ON CONFLICT DO NOTHING""")
                .params(intentId, change.text("merchant_id"), isIntent ? "payment_intent" : "transaction",
                        change.text("id"), change.op(), change.text("status"), change.lsn(),
                        Timestamp.from(change.committedAt()), change.after() == null ? null : change.after().toString())
                .update();
        if (!isIntent) {
            copyTransaction(change, intentId);
        }
    }

    private void copyTransaction(Change change, String intentId) {
        jdbc.sql("""
                INSERT INTO transactions (id, payment_intent_id, merchant_id, amount, currency, status, created_at,
                                          traceparent, lsn)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO UPDATE SET status = excluded.status, lsn = excluded.lsn
                WHERE transactions.lsn < excluded.lsn""")
                .params(change.text("id"), intentId, change.text("merchant_id"), Long.parseLong(change.text("amount")),
                        change.text("currency"), change.text("status"),
                        Timestamp.from(Instant.parse(change.text("created_at"))), change.text("traceparent"),
                        change.lsn())
                .update();
        if ("succeeded".equals(change.text("status")) && !"succeeded".equals(change.previous("status"))) {
            ledger.chargeSucceeded(change.text("id"), change.text("merchant_id"), Long.parseLong(change.text("amount")),
                    change.text("currency"));
        }
        if ("unknown".equals(change.text("status")) && !"unknown".equals(change.previous("status"))) {
            jdbc.sql("""
                    INSERT INTO inquiries (transaction_id, state, next_at, traceparent) VALUES (?, 'open', ?, ?)
                    ON CONFLICT DO NOTHING""")
                    .params(change.text("id"), Timestamp.from(clock.instant().plus(properties.inquiry().delay())),
                            change.text("traceparent"))
                    .update();
        }
    }
}
