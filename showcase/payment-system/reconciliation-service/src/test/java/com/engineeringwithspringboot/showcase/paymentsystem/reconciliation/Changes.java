package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Changes as Debezium sends them: made from the events recorded in contracts/events/examples. */
public final class Changes {

    public static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path EXAMPLES = Path.of("../contracts/events/examples");
    private static final AtomicLong LSN = new AtomicLong(60_000_000);

    private Changes() {
    }

    public static String recorded(String name) {
        try {
            return Files.readString(EXAMPLES.resolve(name + ".json"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static long nextLsn() {
        return LSN.addAndGet(56);
    }

    /** A charge and its payment, as a test names them. */
    public record Charge(String reference, String paymentIntent, String merchantId, long amount, String currency,
                         Instant createdAt) {

        public Charge at(Instant createdAt) {
            return new Charge(reference, paymentIntent, merchantId, amount, currency, createdAt);
        }
    }

    public static ObjectNode transaction(Charge charge, String status, String op, long lsn, Instant committedAt) {
        var event = (ObjectNode) JSON.readTree(recorded("change-transaction-succeeded"));
        var row = (ObjectNode) event.get("after");
        row.put("id", charge.reference()).put("payment_intent_id", charge.paymentIntent()).put("amount", charge.amount());
        if (!status.equals("succeeded")) {
            row.putNull("auth_code").putNull("card_last4").putNull("resolved_by");
        }
        if (status.equals("unknown")) {
            row.put("unknown_reason", "no_answer");
        }
        return finish(event, row, charge, status, op, lsn, committedAt);
    }

    public static ObjectNode intent(Charge charge, String status, String op, long lsn, Instant committedAt) {
        var event = (ObjectNode) JSON.readTree(recorded("change-intent-created"));
        var row = (ObjectNode) event.get("after");
        row.put("id", charge.paymentIntent()).put("amount", charge.amount());
        return finish(event, row, charge, status, op, lsn, committedAt);
    }

    private static ObjectNode finish(ObjectNode event, ObjectNode row, Charge charge, String status, String op, long lsn,
                                     Instant committedAt) {
        row.put("merchant_id", charge.merchantId()).put("currency", charge.currency()).put("status", status)
                .put("created_at", charge.createdAt().toString()).put("updated_at", committedAt.toString());
        ((ObjectNode) event.get("source")).put("lsn", lsn).put("ts_ms", committedAt.toEpochMilli())
                .put("snapshot", op.equals("r") ? "true" : "false");
        event.put("op", op);
        if (op.equals("d")) {
            event.set("before", row).putNull("after");
        } else if (op.equals("u")) {
            event.set("before", row.deepCopy());
        } else {
            event.putNull("before");
        }
        return event;
    }
}
