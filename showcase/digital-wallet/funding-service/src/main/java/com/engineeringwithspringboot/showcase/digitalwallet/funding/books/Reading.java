package com.engineeringwithspringboot.showcase.digitalwallet.funding.books;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.books.NetworkCheck.Difference;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.books.NetworkCheck.OnHold;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.books.NetworkCheck.Sides;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.books.NetworkCheck.Why;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Everything read once. Money moves while that happens, so a doubt needs a second reading.
 *
 * @param said      about each difference, what the network said: tells a new one from one that was looked into
 * @param ledgerOff how far the ledger's totals are from what we have booked, in either direction
 */
record Reading(Sides charged, Sides paidOut, OnHold onHold, List<Difference> differences,
               Map<String, String> said, LedgerOff ledgerOff) {

    record LedgerOff(long toppedUp, long paidOut) {
    }

    boolean raisesDoubts() {
        return unexplained() != 0 || !onHold.agrees();
    }

    /** Only what is unexplained both times is; what was only on its way is in progress. */
    Reading after(Reading first) {
        Set<String> doubted = first.differences.stream().filter(d -> d.why() == Why.unexplained).map(Difference::reference)
                .collect(Collectors.toSet());
        return new Reading(charged, paidOut, onHold, differences.stream()
                .map(d -> d.why() == Why.unexplained && !doubted.contains(d.reference()) ? d.because(Why.in_progress) : d)
                .toList(), said,
                new LedgerOff(Math.min(ledgerOff.toppedUp(), first.ledgerOff.toppedUp()),
                        Math.min(ledgerOff.paidOut(), first.ledgerOff.paidOut())));
    }

    long unexplained() {
        return ledgerOff.toppedUp() + ledgerOff.paidOut() + differences.stream().filter(d -> d.why() == Why.unexplained)
                .mapToLong(d -> Math.abs(d.there() - d.booked())).sum();
    }
}
