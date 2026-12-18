package com.engineeringwithspringboot.showcase.digitalwallet.funding.clients;

/** A service understood the request and refused it: nothing happened, and asking again won't change that. */
public class ClearNo extends RuntimeException {

    private final String code;
    private final Long balance;

    ClearNo(String service, String code, Long balance) {
        super(service + " refused: " + code, null, false, false);
        this.code = code;
        this.balance = balance;
    }

    public String code() {
        return code;
    }

    /** What the payer has, when the wallet refused for that. */
    public Long balance() {
        return balance;
    }
}
