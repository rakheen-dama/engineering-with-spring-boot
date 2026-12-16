package com.engineeringwithspringboot.paymentsystem.payments;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * payment-service's settings, and the options of the episodes it takes part in.
 *
 * @param idempotency  episode 4: {@code check-then-act} ❌ | {@code key}
 * @param networkCall  episode 5: {@code in-transaction} ❌ | {@code record-then-call}
 * @param audit        episode 6: {@code audit-table} ❌ | {@code cdc}
 * @param onTimeout    episode 7: {@code fail} ❌ | {@code inquire} | {@code reverse}
 * @param notifications episode 9: {@code in-request} ❌ | {@code stream}
 * @param requestHashKey keys the hash stored with each idempotency key: a plain SHA-256 of a body holding a card
 *                       could be brute-forced back to the card (known BIN, Luhn digit, expiry and CVC are few guesses)
 */
@ConfigurationProperties("payments")
public record PaymentsProperties(Idempotency idempotency, NetworkCall networkCall, Audit audit, OnTimeout onTimeout,
                                 Notify notifications, Vault vault, Webhooks webhooks, DemoMerchant demoMerchant, Cdc cdc,
                                 String requestHashKey) {

    public enum Idempotency { CHECK_THEN_ACT, KEY }

    public enum NetworkCall { IN_TRANSACTION, RECORD_THEN_CALL }

    public enum Audit { AUDIT_TABLE, CDC }

    public enum OnTimeout { FAIL, INQUIRE, REVERSE }

    public enum Notify { IN_REQUEST, STREAM }

    /** card-vault: where, and how long a charge waits for it (longer than the vault's own wait for the network). */
    public record Vault(URI url, Duration timeout) {
    }

    /** webhook-service, for episode 9's in-request ❌ option only. */
    public record Webhooks(URI url, Duration timeout) {
    }

    /** A merchant created at startup when missing: the merchant stand-in's account (compose and system tests). */
    public record DemoMerchant(String id, String name, String publishableKey, String secretKey) {
    }

    /**
     * The change stream: payment-service registers its own Debezium connector, since it owns the database, the
     * publication (Flyway) and so the slot.
     *
     * @param databaseHost the database as Kafka Connect reaches it (inside the compose network: {@code postgres})
     * @param topicPrefix  topics are {@code <prefix>.public.payment_intents} and {@code <prefix>.public.transactions}
     * @param heartbeat    how often Debezium saves its position even when nothing changed (see ChangeStream)
     */
    public record Cdc(boolean enabled, URI connectUrl, String connector, String slot, String topicPrefix,
                      String databaseHost, int databasePort, String databaseName, String user, String password,
                      int partitions, Duration heartbeat) {
    }
}
