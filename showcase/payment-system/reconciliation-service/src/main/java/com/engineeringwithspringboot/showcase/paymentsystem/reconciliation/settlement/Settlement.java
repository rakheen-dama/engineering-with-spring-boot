package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.ReconciliationProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.CardNetwork;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.CardNetwork.Line;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.PaymentService;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.PaymentService.Charge;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.PaymentService.Verdict;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement.Discrepancies.Kind;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement.Discrepancies.Side;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement.Discrepancies.Subject;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.trace.TraceContexts;
import java.time.Duration;
import java.time.ZoneOffset;
import org.springframework.stereotype.Component;

/**
 * Matches a day's settlement file with our charges, both ways (contracts/README.md, "Discrepancies"). The file has the
 * last word on what was charged: an open charge it lists succeeded; one it should list and doesn't is reversed at the
 * network, so that it can't be charged any more, and failed. What else disagrees is a discrepancy for a person, once
 * payment-service has confirmed how the charge stands (our copy may be behind). Every step may be repeated, so a run
 * that fails half-way is simply run again.
 */
@Component
class Settlement {

    private final CardNetwork network;
    private final PaymentService payments;
    private final Runs runs;
    private final Lines lines;
    private final Charges charges;
    private final Discrepancies discrepancies;
    private final TraceContexts traces;
    private final Duration margin;

    Settlement(CardNetwork network, PaymentService payments, Runs runs, Lines lines, Charges charges,
               Discrepancies discrepancies, TraceContexts traces, ReconciliationProperties properties) {
        this.network = network;
        this.payments = payments;
        this.runs = runs;
        this.lines = lines;
        this.charges = charges;
        this.discrepancies = discrepancies;
        this.traces = traces;
        this.margin = properties.settlement().margin();
    }

    private static final class Tally {
        int matched;
        int resolved;
        int discrepancies;
    }

    /** {@code checkpoint} is called between steps, and throws when the run has to stop. */
    void run(Runs.Run run, Runnable checkpoint) {
        var date = run.date();
        var midnight = date.atStartOfDay(ZoneOffset.UTC).toInstant();
        var file = network.settlementFile(date);
        var tally = new Tally();
        for (var line : file.lines()) {
            checkpoint.run();
            lines.store(date, line);
            match(line, tally);
        }
        // The window reaches a margin back into the day before: its last payments were too young for that day's run. If
        // that day's complete file hasn't been processed, its lines are needed to know which of them were settled.
        if (!runs.completed(date.minusDays(1))) {
            for (var line : network.settlementFile(date.minusDays(1)).lines()) {
                checkpoint.run();
                lines.store(date.minusDays(1), line);
            }
        }
        for (var charge : charges.uncovered(date, midnight.minus(margin), file.cutoff().minus(margin))) {
            checkpoint.run();
            payments.charge(charge.reference()).ifPresent(ours -> check(charge, ours, tally));
        }
        runs.done(run, file.cutoff(), file.lines().size(), tally.matched, tally.resolved, tally.discrepancies);
    }

    /** A line of the file: the network was paid by the customer, and pays us. */
    private void match(Line line, Tally tally) {
        var reference = line.reference();
        discrepancies.close(reference, Kind.MISSING_AT_NETWORK, "found_in_a_later_file");
        var theirs = new Side("approved", line.amount(), line.currency());
        var copy = charges.find(reference);
        if (copy.isPresent() && copy.get().status().equals("succeeded")
                && sameMoney(theirs, copy.get().amount(), copy.get().currency())) {
            agrees(reference, tally);
            return;
        }
        var found = payments.charge(reference);
        if (found.isEmpty()) {
            seen(new Subject(reference, line.order(), line.merchant()), Kind.UNKNOWN_REFERENCE, null, theirs, tally);
            return;
        }
        var ours = found.get();
        boolean open = ours.open();
        if (open) {
            ours = succeed(reference, copy.map(Charges.Copy::traceparent).orElse(null), line.authCode(), tally);
        }
        if (!disagrees(ours, theirs, tally) && !open) {
            agrees(reference, tally);
        }
    }

    /** Whether a charge that the network was paid for failed here, or succeeded with another amount. */
    private boolean disagrees(Charge ours, Side theirs, Tally tally) {
        if (!ours.is("succeeded")) {
            seen(subject(ours), Kind.CHARGED_BUT_FAILED, side(ours), theirs, tally);
            return true;
        }
        if (!sameMoney(theirs, ours.amount(), ours.currency())) {
            seen(subject(ours), Kind.AMOUNT_MISMATCH, side(ours), theirs, tally);
            return true;
        }
        return false;
    }

    private void agrees(String reference, Tally tally) {
        discrepancies.close(reference, Kind.AMOUNT_MISMATCH, "agrees_now");
        tally.matched++;
    }

    /** A charge old enough to be in this file, and isn't. */
    private void check(Charges.Uncovered charge, Charge ours, Tally tally) {
        var reference = charge.reference();
        if (charge.listed()) {
            var now = ours.open() ? succeed(reference, charge.traceparent(), charge.authCode(), tally) : ours;
            disagrees(now, new Side("approved", charge.paid(), charge.paidIn()), tally);
        } else if (ours.open()) {
            var now = traces.continueTrace(charge.traceparent(), "settlement", () -> {
                network.reverse(reference);
                return payments.settle(reference, new Verdict("failed", "settlement", null, "not_settled", null));
            });
            if (now.is("failed")) {
                tally.resolved++;
            } else {
                seen(subject(now), Kind.SETTLED_DIFFERENTLY, side(now),
                        new Side("reversed", now.amount(), now.currency()), tally);
            }
        } else if (ours.is("succeeded")) {
            seen(subject(ours), Kind.MISSING_AT_NETWORK, side(ours), null, tally);
        }
    }

    private Charge succeed(String reference, String traceparent, String authCode, Tally tally) {
        var now = traces.continueTrace(traceparent, "settlement",
                () -> payments.settle(reference, new Verdict("succeeded", "settlement", authCode, null, null)));
        if (now.is("succeeded")) {
            tally.resolved++;
        }
        return now;
    }

    private void seen(Subject subject, Kind kind, Side ours, Side theirs, Tally tally) {
        discrepancies.seen(subject, kind, ours, theirs);
        tally.discrepancies++;
    }

    private static Subject subject(Charge ours) {
        return new Subject(ours.id(), ours.paymentIntent(), ours.merchantId());
    }

    private static Side side(Charge ours) {
        return new Side(ours.status(), ours.amount(), ours.currency());
    }

    private static boolean sameMoney(Side theirs, long amount, String currency) {
        return theirs.amount() == amount && theirs.currency().equalsIgnoreCase(currency);
    }
}
