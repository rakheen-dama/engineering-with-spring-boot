package com.engineeringwithspringboot.paymentsystem.payments.charge;

/** Another request claimed the same idempotency key first; the caller answers from what that request created. */
public class KeyInUse extends RuntimeException {

    public KeyInUse() {
        super(null, null, false, false);
    }
}
