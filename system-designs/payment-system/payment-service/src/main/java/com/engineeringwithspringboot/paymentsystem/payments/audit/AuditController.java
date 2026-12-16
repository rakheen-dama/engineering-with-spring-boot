package com.engineeringwithspringboot.paymentsystem.payments.audit;

import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** The audit-table option's history of one intent, oldest first (episode 6's contract reads it). */
@RestController
class AuditController {

    record Entry(String entity, String entityId, String status, Instant changedAt) {
    }

    private final JdbcClient jdbc;

    AuditController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/internal/audit/{paymentIntentId}")
    List<Entry> history(@PathVariable String paymentIntentId) {
        return jdbc.sql("SELECT entity, entity_id, status, changed_at FROM audit_log WHERE payment_intent_id = ? ORDER BY id")
                .param(paymentIntentId).query(Entry.class).list();
    }
}
