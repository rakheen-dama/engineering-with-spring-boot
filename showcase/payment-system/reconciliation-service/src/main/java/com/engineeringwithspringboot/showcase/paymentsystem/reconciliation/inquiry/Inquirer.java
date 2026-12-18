package com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.inquiry;

import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.CardNetwork;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.NoAnswer;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.PaymentService;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.clients.PaymentService.Verdict;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement.Discrepancies;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement.Discrepancies.Kind;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement.Discrepancies.Side;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.settlement.Discrepancies.Subject;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.support.PollLog;
import com.engineeringwithspringboot.showcase.paymentsystem.reconciliation.trace.TraceContexts;
import java.util.List;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Asks the card network what became of each charge whose outcome is unknown, and has payment-service settle it so. One
 * that the network never received is reversed there first, so that an authorization still on its way is refused when
 * it lands; only then is it failed and the customer free to pay again. Every step may be repeated: a process that dies
 * anywhere in between leaves the inquiry to the next try.
 */
@Component
class Inquirer {

    private static final Logger log = LoggerFactory.getLogger(Inquirer.class);
    /** Asked side by side, each within seconds: a claim's lease is far longer. */
    private static final int BATCH = 4;

    private final Inquiries inquiries;
    private final CardNetwork network;
    private final PaymentService payments;
    private final Discrepancies discrepancies;
    private final TraceContexts traces;
    private final PollLog polls = new PollLog(log, "inquiries");

    Inquirer(Inquiries inquiries, CardNetwork network, PaymentService payments, Discrepancies discrepancies,
             TraceContexts traces) {
        this.inquiries = inquiries;
        this.network = network;
        this.payments = payments;
        this.discrepancies = discrepancies;
        this.traces = traces;
    }

    @Scheduled(fixedDelayString = "${reconciliation.inquiry.poll-interval}")
    void poll() {
        polls.poll(this::askWhatIsDue);
    }

    private void askWhatIsDue() {
        List<Inquiries.Claim> claimed;
        do {
            claimed = inquiries.claim(BATCH);
            try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
                claimed.forEach(claim -> workers.execute(() -> ask(claim)));
            }
        } while (!claimed.isEmpty());
    }

    private void ask(Inquiries.Claim claim) {
        try {
            var result = traces.continueTrace(claim.traceparent(), "inquiry", () -> settle(claim));
            inquiries.resolved(claim, result);
        } catch (NoAnswer e) {
            retryLater(claim, e.getMessage());
        } catch (RuntimeException e) {
            log.error("inquiry about {} failed", claim.reference(), e);
            retryLater(claim, "unexpected error");
        }
    }

    private void retryLater(Inquiries.Claim claim, String error) {
        try {
            if (inquiries.failed(claim, error)) {
                log.warn("gave up asking about {} after {} tries ({}); left for the settlement file", claim.reference(),
                        claim.attempts(), error);
            }
        } catch (RuntimeException e) {
            log.warn("inquiry about {}: {}; not recorded either, so its lease has to run out", claim.reference(), error);
        }
    }

    /** Returns what the inquiry ended with. */
    private String settle(Inquiries.Claim claim) {
        var reference = claim.reference();
        var found = network.inquire(reference);
        String theirs;
        Verdict verdict;
        if (found.isEmpty()) {
            network.reverse(reference);
            theirs = "not_received";
            verdict = new Verdict("failed", "inquiry", null, "not_received", null);
        } else {
            var answer = found.get();
            theirs = answer.status();
            verdict = theirs.equals("approved")
                    ? new Verdict("succeeded", "inquiry", answer.authCode(), null, answer.last4())
                    : new Verdict("failed", "inquiry", null,
                            answer.declineCode() == null ? theirs : answer.declineCode(), answer.last4());
        }
        var ours = payments.settle(reference, verdict);
        if (ours.is(verdict.status())) {
            return theirs;
        }
        discrepancies.seen(new Subject(reference, claim.paymentIntentId(), claim.merchantId()), Kind.SETTLED_DIFFERENTLY,
                new Side(ours.status(), ours.amount(), ours.currency()),
                new Side(theirs, claim.amount(), claim.currency()));
        return "already_settled";
    }
}
