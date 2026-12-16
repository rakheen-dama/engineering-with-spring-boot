package com.engineeringwithspringboot.digitalwallet.wallet.internal;

import static com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds.FUNDING;
import static com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds.IN_TRANSIT;
import static com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds.PAID_OUT;

import com.engineeringwithspringboot.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Leg;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Postings;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Transactions;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.Notice;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.Notifier;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.TransferRequest;
import com.engineeringwithspringboot.digitalwallet.wallet.web.ApiException;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * Money from and to the outside world, posted for funding-service. Each kind is two legs against a system account:
 * <pre>
 *   TOP_UP          sys:funding    → the user        the network confirmed a charge
 *   PAYOUT_HOLD     the user       → sys:in-transit  a cash-out starts: the money can't be spent twice (episode 9)
 *   PAYOUT_SETTLE   sys:in-transit → sys:paid-out    the network paid it
 *   PAYOUT_REVERSE  sys:in-transit → the user        the network failed it: the compensating step
 * </pre>
 * Every posting needs an idempotency key, always claimed as {@link com.engineeringwithspringboot.digitalwallet.wallet.transfer.UniqueKey}
 * does, so funding-service can retry a call whose answer it lost. A payout is settled or reversed, never both: a
 * partial unique index on the payout's reference refuses the second (409).
 */
@Component
public class InternalPostings {

    public enum Kind { TOP_UP, PAYOUT_HOLD, PAYOUT_SETTLE, PAYOUT_REVERSE }

    public record Request(Kind kind, String accountId, long amount, String reference) {
    }

    public record Result(UUID transactionId, Kind kind, String accountId, long amount, String reference, boolean replayed) {
    }

    private final Shards shards;
    private final Postings postings;
    private final Transactions transactions;
    private final Notifier notifier;
    private final WalletProperties properties;

    InternalPostings(Shards shards, Postings postings, Transactions transactions, Notifier notifier,
                     WalletProperties properties) {
        this.shards = shards;
        this.postings = postings;
        this.transactions = transactions;
        this.notifier = notifier;
        this.properties = properties;
    }

    public Result post(Request r, String key) {
        if (key == null || key.isBlank()) {
            throw ApiException.badRequest("Idempotency-Key is required");
        }
        if (r.amount() <= 0) {
            throw ApiException.badRequest("amount must be a positive number of cents");
        }
        var legs = switch (r.kind()) {
            case TOP_UP -> List.of(Leg.debit(FUNDING, r.amount()), Leg.credit(r.accountId(), r.amount()));
            case PAYOUT_HOLD -> List.of(Leg.debit(r.accountId(), r.amount()), Leg.credit(IN_TRANSIT, r.amount()));
            case PAYOUT_SETTLE -> List.of(Leg.debit(IN_TRANSIT, r.amount()), Leg.credit(PAID_OUT, r.amount()));
            case PAYOUT_REVERSE -> List.of(Leg.debit(IN_TRANSIT, r.amount()), Leg.credit(r.accountId(), r.amount()));
        };
        var shard = shards.ofAccount(r.accountId());
        var hash = new TransferRequest(r.kind() + ":" + r.accountId(), r.reference(), r.amount(), key).hash();
        var id = UUID.randomUUID();
        try {
            return shard.inTransaction(properties.springIsolation(), () -> {
                var row = new Transactions.Row(id, r.kind().name(), legs.get(0).account(), legs.get(1).account(),
                        r.amount(), "COMPLETED", key, hash, r.reference());
                if (transactions.insert(shard.db(), row, true) == 0) {
                    var earlier = transactions.byKey(shard.db(), key).orElseThrow();
                    if (!hash.equals(earlier.requestHash())) {
                        throw ApiException.unprocessable("idempotency_key_reused", "key " + key + " was used for a different posting");
                    }
                    return new Result(earlier.id(), r.kind(), r.accountId(), r.amount(), r.reference(), true);
                }
                postings.post(shard.db(), id, legs);
                notifier.completed(shard.db(), Notice.of(id, r.kind().name(), row.fromAccount(), row.toAccount(), r.amount()));
                return new Result(id, r.kind(), r.accountId(), r.amount(), r.reference(), false);
            });
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("payout_outcome_recorded",
                    "payout " + r.reference() + " is already settled or reversed");
        }
    }
}
