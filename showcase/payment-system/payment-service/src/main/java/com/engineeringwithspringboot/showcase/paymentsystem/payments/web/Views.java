package com.engineeringwithspringboot.showcase.paymentsystem.payments.web;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.charges.Transaction;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.intents.PaymentIntent;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.support.Fact;
import java.time.Instant;
import java.util.List;

/** The API's answers (contracts/openapi). */
final class Views {

    private Views() {
    }

    record CardView(String brand, String last4) {

        /** Null until the vault has said which card it is. */
        static CardView of(String brand, String last4) {
            return last4 == null ? null : new CardView(brand, last4);
        }
    }

    record TransactionView(String id, String object, String paymentIntent, long amount, String currency, String status,
                           CardView card, String declineCode, String resolvedBy, Instant createdAt, Instant updatedAt,
                           List<Fact> facts) {

        static TransactionView of(Transaction tx, List<Fact> facts) {
            return new TransactionView(tx.id(), "transaction", tx.paymentIntentId(), tx.amount(), tx.currency(),
                    tx.status(), CardView.of(tx.cardBrand(), tx.cardLast4()), tx.declineCode(), tx.resolvedBy(),
                    tx.createdAt(), tx.updatedAt(), facts);
        }
    }

    record PaymentIntentView(String id, String object, long amount, String currency, String description, String status,
                             String lastError, Instant createdAt, Instant updatedAt, List<TransactionView> transactions) {

        static PaymentIntentView of(PaymentIntent intent, List<TransactionView> transactions) {
            return new PaymentIntentView(intent.id(), "payment_intent", intent.amount(), intent.currency(),
                    intent.description(), intent.status(), intent.lastError(), intent.createdAt(), intent.updatedAt(),
                    transactions);
        }
    }

    /** For reconciliation-service: an attempt as it is now. */
    record TransactionState(String id, String paymentIntent, String merchantId, long amount, String currency,
                            String status, String resolvedBy, Instant createdAt) {

        static TransactionState of(Transaction tx) {
            return new TransactionState(tx.id(), tx.paymentIntentId(), tx.merchantId(), tx.amount(), tx.currency(),
                    tx.status(), tx.resolvedBy(), tx.createdAt());
        }
    }
}
