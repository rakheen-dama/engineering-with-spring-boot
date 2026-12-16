package com.engineeringwithspringboot.paymentsystem.payments.charge;

import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;

/**
 * Test seams in the charge path; the application's own is a no-op. The system tests hand in a bean that holds a
 * request at one of these points (episode 4: both requests have read the intent) or makes it "crash" there
 * (episode 8: before or after the network call, with nothing recorded after it).
 */
public interface ChargeHooks {

    /** After the intent was read, before anything was written. */
    default void afterIntentRead(String paymentIntentId) {
    }

    /** The transaction is recorded as pending; the network hasn't been asked yet. */
    default void beforeNetwork(Transaction tx) {
    }

    /** The network has answered; nothing of the answer is recorded yet. */
    default void afterNetwork(Transaction tx, Outcome outcome) {
    }
}
