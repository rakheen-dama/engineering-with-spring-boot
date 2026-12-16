package com.engineeringwithspringboot.paymentsystem.payments.charge;

/** What a charge pays with: a card's details (sent by the merchant's server, episode 3's ❌) or a card-vault token. */
public sealed interface PaymentMethod {

    record Card(String number, int expMonth, int expYear, String cvc) implements PaymentMethod {

        public String last4() {
            var digits = number == null ? "" : number.replace(" ", "");
            return digits.length() >= 4 ? digits.substring(digits.length() - 4) : null;
        }

        /** Never the number or the code, should a card end up in a log line. */
        @Override
        public String toString() {
            return "Card[**** " + last4() + "]";
        }
    }

    record Token(String id) implements PaymentMethod {
    }
}
