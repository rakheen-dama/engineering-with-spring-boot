package com.engineeringwithspringboot.paymentsystem.payments.audit;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * ❌ History kept by the application: an INSERT next to every UPDATE, in the same transaction. Complete only as long
 * as every code path that changes a status remembers it, including the ones outside this service's code.
 */
public class AuditTable implements AuditTrail {

    private final JdbcClient jdbc;

    public AuditTable(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void record(String paymentIntentId, String entity, String entityId, String status) {
        jdbc.sql("INSERT INTO audit_log (payment_intent_id, entity, entity_id, status) VALUES (?, ?, ?, ?)")
                .params(paymentIntentId, entity, entityId, status).update();
    }
}
