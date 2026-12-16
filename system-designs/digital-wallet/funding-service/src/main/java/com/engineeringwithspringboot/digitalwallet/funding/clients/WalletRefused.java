package com.engineeringwithspringboot.digitalwallet.funding.clients;

/** The wallet said no, for good: {@code insufficient_funds} (422), {@code payout_outcome_recorded} (409), ... */
public class WalletRefused extends RuntimeException {

    private final int status;
    private final String type;

    public WalletRefused(int status, String type, String message) {
        super(status + " " + type + ": " + message);
        this.status = status;
        this.type = type;
    }

    public int status() {
        return status;
    }

    public String type() {
        return type;
    }
}
