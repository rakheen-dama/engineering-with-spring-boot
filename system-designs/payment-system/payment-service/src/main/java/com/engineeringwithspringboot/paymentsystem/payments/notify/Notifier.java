package com.engineeringwithspringboot.paymentsystem.payments.notify;

import com.engineeringwithspringboot.paymentsystem.payments.intent.PaymentIntent;

/**
 * Episode 9: how a merchant hears that a payment changed. {@code in-request} ❌ | {@code stream} (webhook-service
 * reads the change stream; payment-service does nothing).
 */
public interface Notifier {

    void changed(PaymentIntent intent);

    /** The stream option: nothing to do here. */
    final class Stream implements Notifier {
        @Override
        public void changed(PaymentIntent intent) {
        }
    }
}
