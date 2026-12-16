package com.engineeringwithspringboot.digitalwallet.funding.cashout;

/** Episode 9: the order of a cash-out's steps, and what a payout call with no answer means. */
public interface CashOutFlow {

    void run(Payout payout);
}
