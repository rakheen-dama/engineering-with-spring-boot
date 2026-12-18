package com.engineeringwithspringboot.showcase.digitalwallet.wallet.ledger;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused.Code;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * What the database's own rules mean to whoever ran into one. Those about a cash-out's order are answers: funding-service
 * may ask for a step that has been taken, or can't be yet. Any other is a bug of ours, and stays the exception it is.
 */
final class Walls {

    private Walls() {
    }

    static RuntimeException refusal(DataIntegrityViolationException e, Posting posting) {
        if (!(e.getMostSpecificCause() instanceof PSQLException cause) || cause.getServerErrorMessage() == null
                || cause.getServerErrorMessage().getConstraint() == null) {
            return e;
        }
        return switch (cause.getServerErrorMessage().getConstraint()) {
            case "one_top_up", "one_hold", "one_outcome", "one_return" -> new Refused(Code.MOVEMENT_RECORDED,
                    posting.reference() + " already has this step, or the other outcome, under another key");
            case "outcome_needs_hold" -> new Refused(Code.CASH_OUT_NOT_HELD,
                    "no such amount of " + posting.reference() + " is on hold for this account");
            case "return_needs_payout" -> new Refused(Code.CASH_OUT_NOT_PAID,
                    "no such amount of " + posting.reference() + " was paid out for this account");
            default -> e;
        };
    }
}
