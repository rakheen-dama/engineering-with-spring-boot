package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The {@code transactions} table: one row per movement of money, found again by id or idempotency key. */
@Component
public class Transactions {

    public record Row(UUID id, String kind, String fromAccount, String toAccount, long amount, String status,
                      String idempotencyKey, String requestHash, String reference) {
    }

    /**
     * Inserts the row. With {@code claim}, a row that already has this idempotency key wins: nothing is inserted and
     * 0 is returned (if that row's transaction is still running, this waits for it to commit or roll back).
     */
    public int insert(JdbcClient db, Row row, boolean claim) {
        return db.sql("""
                INSERT INTO transactions (id, kind, from_account, to_account, amount, status, idempotency_key,
                                          request_hash, reference)
                VALUES (:id, :kind, :from, :to, :amount, :status, :key, :hash, :reference)
                """ + (claim ? " ON CONFLICT (idempotency_key) DO NOTHING" : ""))
                .param("id", row.id()).param("kind", row.kind()).param("from", row.fromAccount())
                .param("to", row.toAccount()).param("amount", row.amount()).param("status", row.status())
                .param("key", row.idempotencyKey()).param("hash", row.requestHash()).param("reference", row.reference())
                .update();
    }

    public Optional<Row> byKey(JdbcClient db, String key) {
        return db.sql("SELECT * FROM transactions WHERE idempotency_key = :key").param("key", key)
                .query(Row.class).optional();
    }

    public Optional<Row> byId(JdbcClient db, UUID id) {
        return db.sql("SELECT * FROM transactions WHERE id = :id").param("id", id).query(Row.class).optional();
    }

    public void setStatus(JdbcClient db, UUID id, String status) {
        db.sql("UPDATE transactions SET status = :status WHERE id = :id").param("status", status).param("id", id).update();
    }
}
