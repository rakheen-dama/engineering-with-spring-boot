package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.stream;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.inquiry.Inquiries;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ledger.Ledger;
import java.sql.Timestamp;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads payment-service's change stream. One database transaction per change: it is appended to the history and, if it
 * is a charge's, updates our copy, posts the charge to the ledger once it succeeded, and opens an inquiry while its
 * outcome is unknown. The offset is committed afterwards, so a change may come again; each of these writes then finds
 * itself done. A snapshot's reads ({@code op: r}) are handled like any change: that is how we catch up after the
 * stream lost its place.
 */
@Component
class ChangeStream {

    static final String LISTENER = "change-stream";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Ledger ledger;
    private final Inquiries inquiries;

    ChangeStream(JdbcClient jdbc, JsonMapper json, Ledger ledger, Inquiries inquiries) {
        this.jdbc = jdbc;
        this.json = json;
        this.ledger = ledger;
        this.inquiries = inquiries;
    }

    @KafkaListener(id = LISTENER, idIsGroup = false,
            topics = {"${reconciliation.topics.intents}", "${reconciliation.topics.transactions}"})
    @Transactional
    public void onChange(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            return;                                      // the tombstone after a delete
        }
        var change = Change.read(json, record.value());
        append(change);
        if (change.ofTransaction() && !change.deleted()) {
            follow(change);
        }
    }

    private void append(Change change) {
        jdbc.sql("""
                INSERT INTO history (entity, entity_id, lsn, payment_intent_id, merchant_id, op, status, after, committed_at)
                VALUES (:entity, :id, :lsn, :intent, :merchant, :op, :status, :after::jsonb, :committed)
                ON CONFLICT DO NOTHING""")
                .param("entity", change.entity()).param("id", change.id()).param("lsn", change.lsn())
                .param("intent", change.paymentIntentId()).param("merchant", change.text("merchant_id"))
                .param("op", change.op()).param("status", change.deleted() ? null : change.text("status"))
                .param("after", change.deleted() ? null : change.row().toString())
                .param("committed", Timestamp.from(change.committedAt())).update();
    }

    private void follow(Change change) {
        var reference = change.id();
        var merchant = change.text("merchant_id");
        var amount = change.number("amount");
        var currency = change.text("currency");
        var status = change.text("status");
        var traceparent = change.textOrNull("traceparent");
        jdbc.sql("""
                INSERT INTO charges (reference, payment_intent_id, merchant_id, amount, currency, status, traceparent,
                                     created_at, lsn)
                VALUES (:reference, :intent, :merchant, :amount, :currency, :status, :trace, :created, :lsn)
                ON CONFLICT (reference) DO UPDATE SET amount = excluded.amount, currency = excluded.currency,
                    status = excluded.status, traceparent = excluded.traceparent, lsn = excluded.lsn
                WHERE charges.lsn < excluded.lsn""")
                .param("reference", reference).param("intent", change.paymentIntentId()).param("merchant", merchant)
                .param("amount", amount).param("currency", currency).param("status", status)
                .param("trace", traceparent).param("created", Timestamp.from(change.time("created_at")))
                .param("lsn", change.lsn()).update();
        if (status.equals("succeeded")) {
            ledger.charged(reference, merchant, amount, currency);
        } else if (status.equals("unknown")) {
            inquiries.open(new Inquiries.Subject(reference, change.paymentIntentId(), merchant, amount, currency,
                    traceparent), change.committedAt());
        }
    }
}
