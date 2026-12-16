package com.engineeringwithspringboot.paymentsystem.payments.audit;

/**
 * Episode 6: what the application does to keep history. Every status change payment-service makes calls it, inside
 * the transaction that makes the change. {@code audit-table} ❌ writes a row; {@code cdc} writes nothing, because the
 * history is taken from the write-ahead log, where every committed change is, whoever made it.
 */
public interface AuditTrail {

    void record(String paymentIntentId, String entity, String entityId, String status);
}
