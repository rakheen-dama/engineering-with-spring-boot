package com.engineeringwithspringboot.paymentsystem.payments.charge;

import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;

/**
 * Episode 7: what a charge does when the network didn't answer in time. Runs before the outcome is recorded, outside
 * any database transaction (a reversal is a network call). {@code fail} ❌ | {@code inquire} | {@code reverse}.
 */
public interface TimeoutPolicy {

    /** {@code noAnswer} turned into what to record. */
    Outcome after(Transaction tx, Outcome.NoAnswer noAnswer);

    /**
     * ❌ A timeout is a decline. But the issuer may have approved and the answer been lost on the way back: the
     * customer, told it failed, pays again, and is charged twice.
     */
    final class Fail implements TimeoutPolicy {
        @Override
        public Outcome after(Transaction tx, Outcome.NoAnswer noAnswer) {
            return new Outcome.Failed(noAnswer.token(), noAnswer.last4(), "network_timeout", "timeout");
        }
    }

    /**
     * Records {@code unknown} and leaves the intent {@code processing} (no new attempt until it's settled); the
     * change stream carries the unknown transaction to reconciliation-service, which asks the network what it did.
     */
    final class Inquire implements TimeoutPolicy {
        @Override
        public Outcome after(Transaction tx, Outcome.NoAnswer noAnswer) {
            return noAnswer;
        }
    }

    /**
     * What acquirers do over ISO 8583: send a timeout reversal at once, voiding the authorization whether or not it
     * was approved, then call it failed. If the reversal gets no answer either, the outcome stays unknown.
     */
    final class Reverse implements TimeoutPolicy {

        private final VaultClient vault;

        public Reverse(VaultClient vault) {
            this.vault = vault;
        }

        @Override
        public Outcome after(Transaction tx, Outcome.NoAnswer noAnswer) {
            return vault.reverse(tx)
                    ? new Outcome.Failed(noAnswer.token(), noAnswer.last4(), "network_timeout_reversed", "reversal")
                    : noAnswer;
        }
    }
}
