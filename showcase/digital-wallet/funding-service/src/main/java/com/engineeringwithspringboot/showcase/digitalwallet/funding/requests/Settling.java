package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

/** Finds out how top-ups, or cash-outs, ended. One round may be interrupted anywhere and be done again. */
public interface Settling {

    Kind kind();

    void round(Requests.Claim claim);
}
