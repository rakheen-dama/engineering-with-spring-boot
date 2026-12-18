package com.engineeringwithspringboot.showcase.paymentsystem.payments.charges;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.idempotency.IdempotencyKey;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.idempotency.IdempotencyKeys;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.intents.PaymentIntent;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.intents.PaymentIntents;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Ids;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.NotFound;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Refused;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Charges an intent in three steps:
 * <ol>
 *   <li>one transaction claims the idempotency key and the intent, and records the attempt as {@code pending}. It
 *       commits before the network hears of the attempt, so a crash leaves a trace of what was about to happen;</li>
 *   <li>the call to card-vault, with no database connection held: a slow network holds threads, not connections;</li>
 *   <li>a second transaction records the outcome, if nobody settled the attempt meanwhile.</li>
 * </ol>
 * No answer is not a failure: the attempt is {@code unknown} and the intent stays {@code processing}, so it can't be
 * charged again until reconciliation-service has found out.
 */
@Service
public class Charges {

    private static final Logger log = LoggerFactory.getLogger(Charges.class);

    private record Start(Transaction transaction, boolean replayed) {
    }

    private final TransactionTemplate database;
    private final IdempotencyKeys keys;
    private final PaymentIntents intents;
    private final Transactions transactions;
    private final VaultClient vault;
    private final MeterRegistry meters;

    Charges(TransactionTemplate database, IdempotencyKeys keys, PaymentIntents intents, Transactions transactions,
            VaultClient vault, MeterRegistry meters) {
        this.database = database;
        this.keys = keys;
        this.intents = intents;
        this.transactions = transactions;
        this.vault = vault;
        this.meters = meters;
    }

    /** @param key null when the merchant sent none */
    public Transaction charge(String merchantId, String intentId, String cardToken, IdempotencyKey key) {
        var start = database.execute(status -> begin(merchantId, intentId, cardToken, key));
        if (start.replayed()) {
            return start.transaction();
        }
        var id = start.transaction().id();
        var outcome = vault.authorize(start.transaction(), cardToken);
        boolean recorded = database.execute(status -> record(id, outcome));
        var now = transactions.find(id).orElseThrow();
        if (recorded) {
            log.info("attempt {} of payment {}: {}", id, intentId, now.status());
            meters.counter("payments.attempts", "outcome", now.status()).increment();
        } else {
            log.warn("attempt {} of payment {}: {} came too late, it is {} already", id, intentId,
                    outcome.getClass().getSimpleName(), now.status());
            meters.counter("payments.attempts", "outcome", "late").increment();
        }
        return now;
    }

    private Start begin(String merchantId, String intentId, String cardToken, IdempotencyKey key) {
        var id = Ids.next("tx_");
        if (key != null) {
            var used = keys.claim(merchantId, key, id);
            if (!used.equals(id)) {
                return new Start(replay(used), true);
            }
        }
        var intent = intents.startCharge(merchantId, intentId).orElseThrow(() -> notAwaitingCard(merchantId, intentId));
        transactions.insertPending(id, intent, cardToken);
        return new Start(transactions.find(id).orElseThrow(), false);
    }

    private Transaction replay(String id) {
        var transaction = transactions.find(id).orElseThrow();
        if (transaction.is(Transaction.PENDING)) {
            throw new Refused(Refused.Code.IDEMPOTENCY_KEY_IN_USE,
                    "the first request with this idempotency key is still running; try again in a moment");
        }
        return transaction;
    }

    private RuntimeException notAwaitingCard(String merchantId, String intentId) {
        var status = intents.find(merchantId, intentId).map(PaymentIntent::status).orElse(null);
        if (status == null) {
            return new NotFound("no such payment");
        }
        return new Refused(Refused.Code.PAYMENT_NOT_AWAITING_CARD, switch (status) {
            case PaymentIntent.PROCESSING -> "a charge of this payment is under way or its outcome isn't known yet; don't charge again";
            case PaymentIntent.SUCCEEDED -> "this payment is paid";
            case PaymentIntent.CANCELED -> "this payment is canceled";
            default -> "this payment doesn't await a card";
        }).with("paymentStatus", status);
    }

    /** False when the outcome changed nothing: the attempt was settled, or found abandoned, before it came. */
    private boolean record(String id, Outcome outcome) {
        return switch (outcome) {
            case Outcome.Approved approved -> settle(id, Verdict.succeeded(approved));
            case Outcome.Declined declined -> settle(id, Verdict.failed(declined));
            case Outcome.TokenUnusable refused -> settle(id, Verdict.failed(refused));
            case Outcome.NoAnswer none -> transactions.noAnswer(id, none.card());
        };
    }

    /**
     * Reconciliation's verdict on an attempt. The one it already has changes nothing; the opposite one is refused, and
     * reconciliation records a discrepancy.
     */
    public Transaction resolve(String id, Verdict verdict) {
        boolean settled = database.execute(status -> settle(id, verdict));
        var now = transactions.find(id).orElseThrow(() -> new NotFound("no such transaction"));
        if (!now.is(verdict.status())) {
            throw new Refused(Refused.Code.TRANSACTION_SETTLED_DIFFERENTLY, "the transaction has " + now.status())
                    .with("transactionStatus", now.status());
        }
        if (settled) {
            log.info("attempt {} of payment {}: {}, settled by {}", id, now.paymentIntentId(), now.status(), verdict.resolvedBy());
        }
        return now;
    }

    private boolean settle(String id, Verdict verdict) {
        var intentId = transactions.settle(id, verdict);
        intentId.ifPresent(intent -> {
            boolean followed = verdict.status().equals(Transaction.SUCCEEDED)
                    ? intents.endCharge(intent, PaymentIntent.SUCCEEDED, null)
                    : intents.endCharge(intent, PaymentIntent.REQUIRES_PAYMENT_METHOD, verdict.declineCode());
            if (!followed) {
                log.warn("attempt {} is {}, but payment {} wasn't processing: left as it is", id, verdict.status(), intent);
            }
        });
        return intentId.isPresent();
    }
}
