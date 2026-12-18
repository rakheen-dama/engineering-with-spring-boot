package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

/**
 * Names one request of one sender. The sender is part of it: nobody can use up a key of somebody else's, whatever they
 * choose as theirs.
 *
 * @param owner who sent the request: a user id, or {@link #FUNDING}
 */
public record IdempotencyKey(String owner, String value) {

    /** funding-service's postings. Not a user id, so no person's key can be one of them. */
    public static final String FUNDING = "funding-service";
}
