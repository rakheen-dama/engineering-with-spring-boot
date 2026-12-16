package com.engineeringwithspringboot.digitalwallet.funding.cashout;

import com.engineeringwithspringboot.digitalwallet.funding.web.ApiException;
import com.engineeringwithspringboot.digitalwallet.funding.web.Hashes;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** {@code POST /cash-outs}: record the request (once per idempotency key), then run episode 9's flow. */
@Component
public class CashOuts {

    public record Request(String accountId, long amount, String bankAccount) {
    }

    private final Payouts payouts;
    private final CashOutFlow flow;

    CashOuts(Payouts payouts, CashOutFlow flow) {
        this.payouts = payouts;
        this.flow = flow;
    }

    public Payout start(String key, Request r) {
        if (key == null || key.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "Idempotency-Key is required");
        }
        if (r.amount() <= 0 || r.accountId() == null || r.bankAccount() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", "accountId, amount > 0 and bankAccount are required");
        }
        var hash = Hashes.sha256(r.accountId() + "|" + r.amount() + "|" + r.bankAccount());
        var id = UUID.randomUUID();
        if (!payouts.insert(id, r.accountId(), r.amount(), r.bankAccount(), key, hash)) {
            var earlier = payouts.byKey(key).orElseThrow();
            if (!earlier.requestHash().equals(hash)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "idempotency_key_reused",
                        "key " + key + " was used for a different cash-out");
            }
            return resume(earlier);
        }
        flow.run(payouts.find(id).orElseThrow());
        return payouts.find(id).orElseThrow();
    }

    /**
     * Runs the flow again for a payout that never reached the network (a crash after the request was recorded, or
     * after the hold): every step is a wallet posting or a network call under the payout's own keys, so running it
     * again (or twice at once) does each step once. Any other payout is returned as it is.
     */
    public Payout resume(Payout payout) {
        if (!Payouts.UNSENT.contains(payout.status())) {
            return payout;
        }
        flow.run(payout);
        return payouts.find(payout.id()).orElseThrow();
    }
}
