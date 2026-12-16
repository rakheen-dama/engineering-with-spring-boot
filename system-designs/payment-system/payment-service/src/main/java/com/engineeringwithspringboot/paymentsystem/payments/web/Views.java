package com.engineeringwithspringboot.paymentsystem.payments.web;

import com.engineeringwithspringboot.paymentsystem.payments.intent.PaymentIntent;
import com.engineeringwithspringboot.paymentsystem.payments.intent.Transaction;
import java.time.Instant;
import java.util.List;

/** The API's JSON shapes. */
public final class Views {

    private Views() {
    }

    public record IntentView(String id, String object, long amount, String currency, String description,
                             String status, String lastError, Instant created, List<TransactionView> transactions) {

        public static IntentView of(PaymentIntent intent, List<Transaction> transactions) {
            return new IntentView(intent.id(), "payment_intent", intent.amount(), intent.currency(),
                    intent.description(), intent.status(), intent.lastError(), intent.createdAt(),
                    transactions.stream().map(TransactionView::of).toList());
        }
    }

    public record TransactionView(String id, String object, String paymentIntent, String type, long amount,
                                  String currency, String status, String last4, String declineCode,
                                  String resolvedBy, Instant created) {

        public static TransactionView of(Transaction tx) {
            return new TransactionView(tx.id(), "transaction", tx.paymentIntentId(), tx.type(), tx.amount(),
                    tx.currency(), tx.status(), tx.cardLast4(), tx.declineCode(), tx.resolvedBy(), tx.createdAt());
        }
    }
}
