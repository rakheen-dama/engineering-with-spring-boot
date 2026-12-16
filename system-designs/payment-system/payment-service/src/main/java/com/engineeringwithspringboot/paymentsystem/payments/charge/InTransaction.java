package com.engineeringwithspringboot.paymentsystem.payments.charge;

import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ❌ The whole charge in one database transaction, network call included: the natural {@code @Transactional} method.
 * It holds a pooled connection (and the intent's row lock) for as long as the network takes. When the network slows
 * down, every connection ends up waiting on it, and requests that only read a status can't get one.
 */
public class InTransaction implements ChargeFlow {

    private final TransactionTemplate transactions;
    private final ChargeStart start;
    private final VaultClient vault;
    private final TimeoutPolicy timeouts;
    private final Charges charges;
    private final ChargeHooks hooks;

    public InTransaction(TransactionTemplate transactions, ChargeStart start, VaultClient vault, TimeoutPolicy timeouts,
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
        return transactions.execute(status -> {
            var started = start.begin(merchantId, paymentIntentId, method, key, traceparent);
            hooks.beforeNetwork(started.transaction());
            var outcome = vault.authorize(started.transaction(), method);
            hooks.afterNetwork(started.transaction(), outcome);
            if (outcome instanceof Outcome.NoAnswer noAnswer) {
                outcome = timeouts.after(started.transaction(), noAnswer);
            }
            return charges.record(started.transaction(), outcome, "network");
        });
    }
}
