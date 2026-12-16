package com.engineeringwithspringboot.paymentsystem.payments.charge;

/** What came back from card-vault (and the network behind it) for one transaction. */
public sealed interface Outcome {

    /** The card token and last four digits, when card-vault reported them. */
    String token();

    String last4();

    record Approved(String token, String last4, String authCode) implements Outcome {
    }

    /** No money moved: the issuer declined, the card was invalid, or a reversal voided the approval. */
    record Failed(String token, String last4, String code, String resolvedBy) implements Outcome {
    }

    /** No answer in time: the network may or may not have approved. */
    record NoAnswer(String token, String last4, String reason) implements Outcome {
    }
}
