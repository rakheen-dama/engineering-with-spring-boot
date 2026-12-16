package com.engineeringwithspringboot.digitalwallet.funding;

import java.util.UUID;

/** Test seams in funding-service, like the wallet's: hold a request at a point, or "crash" there. */
public interface FundingHooks {

    enum Point {
        /** The network answered a top-up's charge, before the answer is recorded. Episode 7b's crash. */
        AFTER_CHARGE_CALL,
        /** A cash-out's first step is done (payout-first: the network has it; the others: the wallet holds it). Episode 9. */
        CASH_OUT_FIRST_STEP_DONE
    }

    void at(Point point, UUID id);
}
