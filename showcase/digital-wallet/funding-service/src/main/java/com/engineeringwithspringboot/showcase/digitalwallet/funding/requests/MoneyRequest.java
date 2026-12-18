package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.methods.PaymentMethod;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused.Code;
import java.time.Instant;

/**
 * A top-up or a cash-out, as it stood when it was read.
 *
 * @param id            also the network's key and reference, and part of every key at the wallet
 * @param learnedBy     null while it has no outcome
 * @param reasonCode    why it was declined, given back or returned
 * @param networkAmount what the network says it took or paid; null until it says so
 * @param noOutcome     it needs a person only because nobody could say for so long how it ended: we go on asking
 * @param questions     how often a worker has claimed it: names the round under way
 */
public record MoneyRequest(Kind kind, String id, String userId, String accountId, long amount, PaymentMethod method,
                           Status status, boolean noOutcome, String learnedBy, String reasonCode, Long networkAmount,
                           int questions,
                           Instant nextCheckAt, String traceparent, Instant createdAt) {

    /** We still want to know how it ends. */
    public boolean unsettled() {
        return status.open() || noOutcome;
    }

    /** A key names one request: the same one again is welcome, another one is refused. */
    public void mustBe(String methodId, long amount) {
        if (amount != this.amount || !methodId.equals(method.id())) {
            throw new Refused(Code.IDEMPOTENCY_KEY_REUSED, "this key came with another request; use a new one");
        }
    }
}
