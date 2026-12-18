package com.engineeringwithspringboot.showcase.digitalwallet.funding.books;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.List;

/**
 * What one comparison found, as the API shows it and as it is kept. Amounts are cents.
 *
 * @param charged     what the network charged, against what is credited here
 * @param paidOut     what the network paid out and didn't get back, against what is paid here
 * @param unexplained cents that differ and have no name; must be 0
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record NetworkCheck(long id, Instant startedAt, Instant finishedAt, boolean agrees, Sides charged, Sides paidOut,
                    OnHold onHold, List<Difference> differences, long unexplained) {

    enum Why {
        in_progress, needs_person, unexplained
    }

    record Sides(long there, long here) {
    }

    record OnHold(long ledger, long openCashOuts) {

        boolean agrees() {
            return ledger == openCashOuts;
        }
    }

    /** One top-up or cash-out where the network and we don't say the same (contracts/README.md, "The books"). */
    record Difference(String kind, String reference, long there, long here, long booked, Why why, Instant since) {

        Difference because(Why reason) {
            return new Difference(kind, reference, there, here, booked, reason, since);
        }
    }
}
