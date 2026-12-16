package com.engineeringwithspringboot.paymentsystem.payments.charge;

import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;

/**
 * Episode 5: where the database transactions sit around the network call. {@code in-transaction} ❌ |
 * {@code record-then-call}.
 */
public interface ChargeFlow {

    Transaction charge(String merchantId, String paymentIntentId, PaymentMethod method, IdempotencyKey key,
                       String traceparent);
}
