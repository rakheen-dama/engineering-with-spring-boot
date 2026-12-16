package com.engineeringwithspringboot.paymentsystem.payments.charge;

import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Two short database transactions with the network call between them, outside both:
 * <ol>
 *   <li>claim the intent and record the attempt as {@code pending} (committed before the network hears of it, so a
 *       crash leaves a trace of what we were about to do);</li>
 *   <li>call card-vault, holding no connection;</li>
 *   <li>record the outcome.</li>
 * </ol>
 * A slow network holds threads, not database connections.
 */
public class RecordThenCall implements ChargeFlow {

    private final TransactionTemplate transactions;
    private final ChargeStart start;
    private final VaultClient vault;
    private final TimeoutPolicy timeouts;
    private final Charges charges;
    private final ChargeHooks hooks;

    public RecordThenCall(TransactionTemplate transactions, ChargeStart start, VaultClient vault, TimeoutPolicy timeouts,
                          Charges charges, ChargeHooks hooks) {
        this.transactions = transactions;
        this.start = start;
        this.vault = vault;
        this.timeouts = timeouts;
        this.charges = charges;
        this.hooks = hooks;
    }

    @Override
    public Transaction charge(String merchantId, String paymentIntentId, PaymentMethod method, IdempotencyKey key,
                              String traceparent) {
        var started = transactions.execute(status -> start.begin(merchantId, paymentIntentId, method, key, traceparent));
        var tx = started.transaction();
        hooks.beforeNetwork(tx);
        var outcome = vault.authorize(tx, method);
        hooks.afterNetwork(tx, outcome);
        var toRecord = outcome instanceof Outcome.NoAnswer noAnswer ? timeouts.after(tx, noAnswer) : outcome;
        return transactions.execute(status -> charges.record(tx, toRecord, "network"));
    }
}
