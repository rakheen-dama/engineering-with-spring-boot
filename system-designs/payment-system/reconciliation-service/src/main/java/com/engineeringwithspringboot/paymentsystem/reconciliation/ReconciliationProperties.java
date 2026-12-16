package com.engineeringwithspringboot.paymentsystem.reconciliation;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param sources episode 8: {@code inquiry-only} ❌ | {@code settlement-file}
 * @param ledger  episode 10: {@code balance-table} ❌ | {@code double-entry}
 */
@ConfigurationProperties("reconciliation")
public record ReconciliationProperties(Sources sources, Ledger ledger, Topics topics, String group, Service network,
                                       Service payments, Inquiry inquiry, Settlement settlement) {

    public enum Sources { INQUIRY_ONLY, SETTLEMENT_FILE }

    public enum Ledger { BALANCE_TABLE, DOUBLE_ENTRY }

    /** payment-service's change stream. */
    public record Topics(String intents, String transactions) {
    }

    public record Service(URI url, Duration timeout) {
    }

    /**
     * Inquiries for {@code unknown} transactions: the first after {@code delay} (time for a slow authorization to land),
     * then backing off from {@code backoff}, doubling, for at most {@code maxAttempts}.
     */
    public record Inquiry(Duration delay, Duration backoff, int maxAttempts, Duration interval) {
    }

    /**
     * @param margin  a transaction younger than this at the file's cutoff is left for the next file (it may have
     *                reached the network after the cut)
     * @param enabled run the job daily on its own (off in the tests, which call it)
     */
    public record Settlement(Duration margin, boolean enabled) {
    }
}
