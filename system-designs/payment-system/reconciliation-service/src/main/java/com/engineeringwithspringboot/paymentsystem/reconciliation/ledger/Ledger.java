package com.engineeringwithspringboot.paymentsystem.reconciliation.ledger;

import java.util.List;

/**
 * Episode 10: where money is accounted for. Called with each transaction that became {@code succeeded} (from the
 * change stream, in the same database transaction as its history row) and each settlement-file line.
 * {@code balance-table} ❌ | {@code double-entry}.
 */
public interface Ledger {

    /** A charge succeeded: we owe the merchant {@code amount}, and the network owes us. */
    void chargeSucceeded(String transactionId, String merchantId, long amount, String currency);

    /** The network's settlement file lists {@code reference}: it paid us {@code amount}. */
    void settled(String reference, String merchantId, long amount, String currency);

    /** What we owe the merchant, per currency. */
    List<Balance> balance(String merchantId);

    /** Transactions whose clearing account doesn't net to zero: money stuck between us and the network. */
    List<OpenItem> clearing();

    record Balance(String currency, long amount) {
    }

    /** {@code amount} > 0: we booked a charge the network hasn't settled; < 0: it settled one we never booked. */
    record OpenItem(String reference, String merchantId, String currency, long amount) {
    }
}
