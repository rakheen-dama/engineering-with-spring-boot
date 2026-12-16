package com.engineeringwithspringboot.paymentsystem.payments.charge;

import com.engineeringwithspringboot.paymentsystem.payments.Ids;
import com.engineeringwithspringboot.paymentsystem.payments.intent.PaymentIntent;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Payments;
import com.engineeringwithspringboot.paymentsystem.payments.web.ApiException;

/**
 * Claims the idempotency key, then moves the intent with one conditional UPDATE
 * ({@code ... WHERE status = 'requires_payment_method'}): a second request waits for the first's row lock and then
 * finds the intent already {@code processing}. Exactly one attempt per intent at a time, with or without a key; the
 * key adds that a retry gets the first request's result instead of an error.
 */
public class ConditionalStart implements ChargeStart {

    private final Payments payments;
    private final IdempotencyKeys keys;
    private final ChargeHooks hooks;

    public ConditionalStart(Payments payments, IdempotencyKeys keys, ChargeHooks hooks) {
        this.payments = payments;
        this.keys = keys;
        this.hooks = hooks;
    }

    @Override
    public Started begin(String merchantId, String paymentIntentId, PaymentMethod method, IdempotencyKey key,
                         String traceparent) {
        var intent = payments.intent(merchantId, paymentIntentId)
                .orElseThrow(() -> ApiException.notFound("payment intent " + paymentIntentId));
        hooks.afterIntentRead(paymentIntentId);
        var id = Ids.next("tx_");
        if (key != null && !keys.claim(merchantId, key, id)) {
            throw new KeyInUse();
        }
        if (!payments.moveIntent(intent.id(), PaymentIntent.REQUIRES_PAYMENT_METHOD, PaymentIntent.PROCESSING, null)) {
            var now = payments.intent(intent.id()).map(PaymentIntent::status).orElse("missing");
            throw ApiException.conflict("payment_intent_unexpected_state", "payment intent is " + now);
        }
        var tx = payments.insertTransaction(id, intent, Charges.token(method), Charges.last4(method), traceparent);
        return new Started(intent, tx);
    }
}
