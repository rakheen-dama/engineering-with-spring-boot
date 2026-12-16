package com.engineeringwithspringboot.paymentsystem.payments.charge;

/** The merchant's {@code Idempotency-Key} header, and a hash of the request it came with. */
public record IdempotencyKey(String key, String requestHash) {
}
