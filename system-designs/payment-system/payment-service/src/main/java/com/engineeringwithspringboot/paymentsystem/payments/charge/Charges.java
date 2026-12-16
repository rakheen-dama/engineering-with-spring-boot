package com.engineeringwithspringboot.paymentsystem.payments.charge;

import com.engineeringwithspringboot.paymentsystem.payments.intent.PaymentIntent;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Payments;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;
import com.engineeringwithspringboot.paymentsystem.payments.web.ApiException;
import org.springframework.stereotype.Component;

/** Recording what happened to a transaction, and the intent with it. Runs inside a database transaction. */
@Component
public class Charges {

    private final Payments payments;

    Charges(Payments payments) {
        this.payments = payments;
    }

    /**
     * Records {@code outcome} for a transaction whose outcome is still open; the intent follows:
     * <ul>
     *   <li>approved → transaction and intent {@code succeeded};</li>
     *   <li>failed → transaction {@code failed}, intent back to {@code requires_payment_method} (pay again);</li>
     *   <li>no answer → transaction {@code unknown}, intent stays {@code processing}.</li>
     * </ul>
     * If someone else settled the transaction first (an inquiry, the settlement file), their answer stands.
     */
    public Transaction record(Transaction tx, Outcome outcome, String resolvedBy) {
        switch (outcome) {
            case Outcome.Approved a -> {
                if (payments.settleTransaction(tx, Transaction.SUCCEEDED, a.token(), a.last4(), a.authCode(), null,
                        resolvedBy)) {
                    payments.moveIntent(tx.paymentIntentId(), PaymentIntent.PROCESSING, PaymentIntent.SUCCEEDED, null);
                }
            }
            case Outcome.Failed f -> {
                if (payments.settleTransaction(tx, Transaction.FAILED, f.token(), f.last4(), null, f.code(),
                        f.resolvedBy() == null ? resolvedBy : f.resolvedBy())) {
                    payments.moveIntent(tx.paymentIntentId(), PaymentIntent.PROCESSING,
                            PaymentIntent.REQUIRES_PAYMENT_METHOD, f.code());
                }
            }
            case Outcome.NoAnswer n -> payments.markUnknown(tx, n.token(), n.last4());
        }
        return payments.transaction(tx.id()).orElseThrow();
    }

    /** Reconciliation's verdict on an open transaction. Conflict if it was settled differently already. */
    public Transaction resolve(String transactionId, Outcome outcome, String resolvedBy) {
        var tx = payments.transaction(transactionId).orElseThrow(() -> ApiException.notFound("transaction " + transactionId));
        var after = record(tx, outcome, resolvedBy);
        var wanted = outcome instanceof Outcome.Approved ? Transaction.SUCCEEDED : Transaction.FAILED;
        if (!wanted.equals(after.status())) {
            throw ApiException.conflict("transaction_settled", "transaction is " + after.status());
        }
        return after;
    }

    static String token(PaymentMethod method) {
        return method instanceof PaymentMethod.Token t ? t.id() : null;
    }

    static String last4(PaymentMethod method) {
        return method instanceof PaymentMethod.Card c ? c.last4() : null;
    }
}
