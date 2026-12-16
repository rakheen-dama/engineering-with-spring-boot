package com.engineeringwithspringboot.paymentsystem.payments.charge;

import com.engineeringwithspringboot.paymentsystem.payments.intent.PaymentIntent;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;

/**
 * Episode 4: the first step of a charge, inside a database transaction. It claims the intent (to
 * {@code processing}) and records the attempt as {@code pending} before the network is asked anything.
 * {@code check-then-act} ❌ | {@code key}.
 */
public interface ChargeStart {

    record Started(PaymentIntent intent, Transaction transaction) {
    }

    /** {@code key} may be null (the merchant sent none). */
    Started begin(String merchantId, String paymentIntentId, PaymentMethod method, IdempotencyKey key,
                  String traceparent);
}
