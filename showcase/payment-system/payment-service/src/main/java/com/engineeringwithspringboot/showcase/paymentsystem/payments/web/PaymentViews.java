package com.engineeringwithspringboot.showcase.paymentsystem.payments.web;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.charges.AttemptFacts;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.charges.Transaction;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.charges.Transactions;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.intents.PaymentIntent;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.web.Views.PaymentIntentView;
import com.engineeringwithspringboot.showcase.paymentsystem.payments.web.Views.TransactionView;
import org.springframework.stereotype.Component;

/** A payment with its attempts and their facts: the same for a merchant's server and for the dashboard. */
@Component
class PaymentViews {

    private final Transactions transactions;
    private final AttemptFacts facts;

    PaymentViews(Transactions transactions, AttemptFacts facts) {
        this.transactions = transactions;
        this.facts = facts;
    }

    PaymentIntentView of(PaymentIntent intent) {
        return PaymentIntentView.of(intent, transactions.of(intent.id()).stream().map(this::of).toList());
    }

    TransactionView of(Transaction tx) {
        return TransactionView.of(tx, facts.of(tx));
    }
}
