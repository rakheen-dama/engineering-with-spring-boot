package com.engineeringwithspringboot.showcase.paymentsystem.payments.idempotency;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Refused;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;

/**
 * Each key with what its request created. No answer is stored: a retry is answered from the resource as it is now.
 */
@Repository
public class IdempotencyKeys {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyKeys.class);
    private static final int BATCH = 1_000;

    private record Stored(String requestHash, String resourceId) {
    }

    private final JdbcClient jdbc;
    private final PaymentsProperties properties;

    IdempotencyKeys(JdbcClient jdbc, PaymentsProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    /**
     * Claims the key for {@code newId}, or says what it created before. Runs in the transaction that creates the
     * resource, so a crash or a refusal leaves both or neither. While another request holds the key uncommitted, this
     * waits for it.
     */
    public String claim(String merchantId, IdempotencyKey key, String newId) {
        var stored = jdbc.sql("""
                INSERT INTO idempotency_keys (merchant_id, key, request_hash, resource_id)
                VALUES (:merchant, :key, :hash, :resource)
                ON CONFLICT (merchant_id, key) DO UPDATE
                SET replays = idempotency_keys.replays + 1, replayed_at = clock_timestamp()
                RETURNING request_hash, resource_id""")
                .param("merchant", merchantId).param("key", key.key()).param("hash", key.requestHash())
                .param("resource", newId).query(Stored.class).single();
        if (!stored.requestHash().equals(key.requestHash())) {
            throw new Refused(Refused.Code.IDEMPOTENCY_KEY_REUSED,
                    "this idempotency key came with another request before; use a new key for a new request");
        }
        return stored.resourceId();
    }

    @Scheduled(cron = "0 20 * * * *")
    public void deleteOld() {
        int total = 0;
        int deleted;
        try {
            do {
                deleted = jdbc.sql("""
                        DELETE FROM idempotency_keys WHERE (merchant_id, key) IN (
                            SELECT merchant_id, key FROM idempotency_keys
                            WHERE created_at < now() - make_interval(secs => :keep)
                            ORDER BY created_at LIMIT :batch FOR UPDATE SKIP LOCKED)""")
                        .param("keep", properties.idempotencyRetention().toSeconds()).param("batch", BATCH).update();
                total += deleted;
            } while (deleted == BATCH);
        } catch (DataAccessException e) {
            log.warn("idempotency keys not cleaned up this time: {}", e.getMostSpecificCause().getMessage());
        }
        if (total > 0) {
            log.info("deleted {} idempotency keys older than {}", total, properties.idempotencyRetention());
        }
    }
}
