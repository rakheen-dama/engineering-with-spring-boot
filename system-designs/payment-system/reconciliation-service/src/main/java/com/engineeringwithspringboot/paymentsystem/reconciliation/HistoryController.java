package com.engineeringwithspringboot.paymentsystem.reconciliation;

import java.time.Instant;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** The audit history of one payment, in the order its changes were committed (WAL position). */
@RestController
class HistoryController {

    record Entry(String entity, String entityId, String op, String status, long lsn, Instant committedAt) {
    }

    record Inquiry(String transactionId, String state, int attempts, String result) {
    }

    private final JdbcClient jdbc;

    HistoryController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Through the gateway: only the merchant's own payments. */
    @GetMapping("/v1/payment-intents/{id}/history")
    ResponseEntity<List<Entry>> history(@RequestHeader("X-Merchant-Id") String merchantId, @PathVariable String id) {
        var entries = jdbc.sql("""
                SELECT entity, entity_id, op, status, lsn, committed_at FROM history
                WHERE payment_intent_id = ? AND merchant_id = ? ORDER BY lsn, entity""")
                .params(id, merchantId).query(Entry.class).list();
        return entries.isEmpty() ? ResponseEntity.notFound().build() : ResponseEntity.ok(entries);
    }

    @GetMapping("/internal/history/{id}")
    List<Entry> internal(@PathVariable String id) {
        return jdbc.sql("SELECT entity, entity_id, op, status, lsn, committed_at FROM history WHERE payment_intent_id = ? ORDER BY lsn, entity")
                .param(id).query(Entry.class).list();
    }

    @GetMapping("/internal/inquiries/{transactionId}")
    ResponseEntity<Inquiry> inquiry(@PathVariable String transactionId) {
        return ResponseEntity.of(jdbc.sql("SELECT transaction_id, state, attempts, result FROM inquiries WHERE transaction_id = ?")
                .param(transactionId).query(Inquiry.class).optional());
    }
}
