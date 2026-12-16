package com.engineeringwithspringboot.paymentsystem.payments.charge;

import com.engineeringwithspringboot.paymentsystem.payments.Ids;
import com.engineeringwithspringboot.paymentsystem.payments.intent.PaymentIntent;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Payments;
import com.engineeringwithspringboot.paymentsystem.payments.web.ApiException;

/**
 * ❌ Reads the intent, checks it awaits payment, then writes. Two requests for one intent (a double click, or a retry
 * sent while the first is still running) can both read {@code requires_payment_method} before either writes, and
 * both go on to the network. It ignores {@code Idempotency-Key} too, so a retry is just another charge.
 */
public class CheckThenAct implements ChargeStart {

    private final Payments payments;
    private final ChargeHooks hooks;

    public CheckThenAct(Payments payments, ChargeHooks hooks) {
        this.payments = payments;
        this.hooks = hooks;
    }

    @Override
    public Started begin(String merchantId, String paymentIntentId, PaymentMethod method, IdempotencyKey key,
                         String traceparent) {
        var intent = payments.intent(merchantId, paymentIntentId)
                .orElseThrow(() -> ApiException.notFound("payment intent " + paymentIntentId));
        hooks.afterIntentRead(paymentIntentId);
        if (!PaymentIntent.REQUIRES_PAYMENT_METHOD.equals(intent.status())) {
            throw ApiException.conflict("payment_intent_unexpected_state", "payment intent is " + intent.status());
        }
        payments.setIntent(intent.id(), PaymentIntent.PROCESSING, null);
        var tx = payments.insertTransaction(Ids.next("tx_"), intent, Charges.token(method), Charges.last4(method),
                traceparent);
        return new Started(intent, tx);
    }
}
