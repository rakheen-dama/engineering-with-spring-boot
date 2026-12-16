package com.engineeringwithspringboot.paymentsystem.payments.charge;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Episode 4: keys merchants send with a POST, each with what it created. A key is claimed in the same transaction
 * that creates its resource, so a crash leaves both or neither; and a retry is answered from the resource as it is
 * now, so there is no saved response to go stale (or to be missing after a crash).
 */
@Repository
public class IdempotencyKeys {

    public record Stored(String requestHash, String resourceId) {
    }

    private final JdbcClient jdbc;

    IdempotencyKeys(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Stored> find(String merchantId, String key) {
        return jdbc.sql("SELECT request_hash, resource_id FROM idempotency_keys WHERE merchant_id = ? AND key = ?")
                .params(merchantId, key).query(Stored.class).optional();
    }

    /**
     * Claims the key for {@code resourceId}. False if it was taken: by a finished request, or by one still running
     * (its INSERT holds the key until it commits, so this waits for it, then sees it taken).
     */
    public boolean claim(String merchantId, IdempotencyKey key, String resourceId) {
        return jdbc.sql("""
                INSERT INTO idempotency_keys (merchant_id, key, request_hash, resource_id) VALUES (?, ?, ?, ?)
                ON CONFLICT (merchant_id, key) DO NOTHING""")
                .params(merchantId, key.key(), key.requestHash(), resourceId).update() == 1;
    }
}
