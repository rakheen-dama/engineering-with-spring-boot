package com.engineeringwithspringboot.showcase.digitalwallet.funding.cashouts;

import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.GIVEN_BACK;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.NEEDS_PERSON;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.ON_HOLD;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.PAID;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.REFUSED;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.REQUESTED;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.RETURNED;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.SENT;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.UNCONFIRMED;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.ClearNo;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.NetworkClient;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.NetworkClient.Transfer;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.NetworkClient.What;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.NoAnswer;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.WalletClient;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.WalletClient.Step;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.methods.PaymentMethod;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.methods.PaymentMethods;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Kind;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.LearnedBy;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.MoneyRequest;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Requests;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Requests.Claim;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Settling;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Started;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Money;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused.Code;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Money out to a bank: held at the wallet first, then paid once by the network, and given back only on a clear no. Every
 * step has a key of the cash-out's own, so a request or a round that was cut off anywhere is done again.
 */
@Component
public class CashOuts implements Settling {

    private static final Logger log = LoggerFactory.getLogger(CashOuts.class);
    private static final Set<Status> HELD = Set.of(ON_HOLD, SENT, UNCONFIRMED);
    /** Where an outcome may still come from: {@link Requests} lets only those out of the last that had none. */
    private static final Set<Status> UNSETTLED = Set.of(ON_HOLD, SENT, UNCONFIRMED, NEEDS_PERSON);
    /** The gateway waits 25 s. */
    private static final Duration ANSWER_WITHIN = Duration.ofSeconds(22);

    private final Requests requests;
    private final PaymentMethods methods;
    private final WalletClient wallet;
    private final NetworkClient network;
    private final Duration posting;

    CashOuts(Requests requests, PaymentMethods methods, WalletClient wallet, NetworkClient network,
             FundingProperties properties) {
        this.requests = requests;
        this.methods = methods;
        this.wallet = wallet;
        this.network = network;
        this.posting = properties.wallet().postingTimeout().multipliedBy(2).plus(properties.wallet().accountTimeout());
    }

    @Override
    public Kind kind() {
        return Kind.CASH_OUT;
    }

    public Started start(String userId, String key, String methodId, long amount) {
        long begun = System.nanoTime();
        var earlier = requests.byKey(Kind.CASH_OUT, userId, key);
        if (earlier.isPresent()) {
            return repeat(earlier.get(), methodId, amount);
        }
        var accountId = wallet.accountOf(userId);
        var method = methods.usable(userId, methodId, PaymentMethod.BANK);
        var id = requests.add(Kind.CASH_OUT, userId, key, accountId, method, amount);
        if (id.isEmpty()) {
            return repeat(requests.byKey(Kind.CASH_OUT, userId, key).orElseThrow(), methodId, amount);
        }
        var cashOut = requests.get(Kind.CASH_OUT, id.get());
        if (hold(cashOut)) {
            try {
                send(cashOut);
            } catch (ClearNo no) {
                var took = Duration.ofNanos(System.nanoTime() - begun);
                // Else the worker does it: the network, asked again, refuses again.
                if (took.plus(posting).compareTo(ANSWER_WITHIN) <= 0) {
                    giveBack(cashOut, LearnedBy.ANSWER, no.code());
                }
            }
        }
        var now = requests.get(Kind.CASH_OUT, cashOut.id());
        refuseIfRefused(now);
        return Started.now(now);
    }

    private Started repeat(MoneyRequest earlier, String methodId, long amount) {
        earlier.mustBe(methodId, amount);
        refuseIfRefused(earlier);
        return Started.before(earlier);
    }

    private void refuseIfRefused(MoneyRequest cashOut) {
        if (cashOut.status() == REFUSED) {
            long balance = requests.balanceWhenRefused(cashOut);
            throw new Refused(Code.INSUFFICIENT_FUNDS, "You have " + Money.text(balance)).with("balance", balance);
        }
    }

    /** True: the money is on hold, and nobody else has gone on from here. */
    private boolean hold(MoneyRequest cashOut) {
        try {
            return requests.held(cashOut, post(Step.CASH_OUT_HOLD, cashOut));
        } catch (ClearNo no) {
            if (no.balance() != null) {
                requests.refused(cashOut, no.balance());
            } else {
                log.error("{}: the wallet won't hold it ({}); a person has to look", cashOut.id(), no.code());
                requests.end(cashOut, Set.of(REQUESTED), NEEDS_PERSON, null, null, null);
            }
        } catch (NoAnswer e) {
            log.debug("{}: not known to be on hold; a later round finds out", cashOut.id());
        }
        return false;
    }

    /** Empty: no answer, so nobody knows. A clear no is the caller's to act on. */
    private Optional<Transfer> send(MoneyRequest cashOut) {
        try {
            var payout = network.payout(cashOut.id(), cashOut.amount(), cashOut.method().networkId());
            accepted(cashOut, payout);
            return Optional.of(payout);
        } catch (NoAnswer e) {
            requests.unanswered(cashOut);
            return Optional.empty();
        }
    }

    private void accepted(MoneyRequest cashOut, Transfer payout) {
        requests.known(cashOut, payout.id());
        requests.goOn(cashOut, Set.of(ON_HOLD, UNCONFIRMED), SENT);
    }

    /** The movement's id. */
    private String post(Step step, MoneyRequest cashOut) {
        return wallet.post(step, cashOut.accountId(), cashOut.amount(), cashOut.id());
    }

    @Override
    public void round(Claim claim) {
        var cashOut = claim.request();
        try {
            if (cashOut.status() == REQUESTED) {
                if (hold(cashOut)) {
                    send(cashOut);
                }
                return;
            }
            ask(claim);
        } catch (ClearNo no) {
            giveBack(cashOut, LearnedBy.ANSWER, no.code());
        }
    }

    private void ask(Claim claim) {
        var cashOut = claim.request();
        Optional<Transfer> payout;
        try {
            payout = network.find(What.PAYOUT, cashOut.id());
        } catch (NoAnswer e) {
            giveUp(cashOut, claim.silent());
            return;
        }
        if (!cashOut.unsettled()) {
            afterTheEnd(claim, payout);
            return;
        }
        if (payout.isEmpty() && cashOut.status().open() && !claim.tooOld()) {
            payout = send(cashOut);                             // never heard of: again, under the same key
        }
        if (payout.isPresent()) {
            heard(cashOut, payout.get(), claim.learnedBy());
        } else {
            giveUp(cashOut, claim.tooOld());
        }
    }

    /** A bank can send back what it was paid. Nothing else changes a cash-out that has ended; the books show it. */
    private void afterTheEnd(Claim claim, Optional<Transfer> payout) {
        var cashOut = claim.request();
        if (cashOut.status() == PAID && payout.isPresent() && payout.get().status().equals("returned")
                && payout.get().amount() == cashOut.amount()) {
            returned(cashOut, payout.get(), claim.learnedBy());
        } else {
            requests.rest(cashOut);
        }
    }

    private void heard(MoneyRequest cashOut, Transfer payout, LearnedBy learnedBy) {
        var status = payout.status();
        if (!Set.of("paid", "failed", "returned").contains(status)) {
            accepted(cashOut, payout);                          // still under way, for as long as it takes
            return;
        }
        if (payout.amount() != cashOut.amount()) {
            log.error("{}: the network paid out another amount than it was asked to; it stays on hold", cashOut.id());
            requests.moved(cashOut, payout.id(), status.equals("paid") ? payout.amount() : 0);
            requests.end(cashOut, UNSETTLED, NEEDS_PERSON, learnedBy, null, null);
        } else if (status.equals("failed")) {
            requests.known(cashOut, payout.id());
            giveBack(cashOut, learnedBy, payout.failureCode());
        } else if (paid(cashOut, payout, learnedBy)) {
            if (status.equals("returned")) {
                returned(cashOut, payout, learnedBy);           // it stays due until this is booked as well
            } else {
                requests.rest(cashOut);
            }
        }
    }

    private boolean paid(MoneyRequest cashOut, Transfer payout, LearnedBy learnedBy) {
        requests.moved(cashOut, payout.id(), payout.amount());
        return booked(Step.CASH_OUT_PAID, cashOut)
                .filter(movement -> requests.reach(cashOut, UNSETTLED, PAID, learnedBy, movement)).isPresent();
    }

    private void returned(MoneyRequest cashOut, Transfer payout, LearnedBy learnedBy) {
        booked(Step.CASH_OUT_RETURNED, cashOut).ifPresent(movement ->
                requests.end(cashOut, Set.of(PAID), RETURNED, learnedBy, payout.failureCode(), movement));
    }

    private void giveBack(MoneyRequest cashOut, LearnedBy learnedBy, String reason) {
        booked(Step.CASH_OUT_GIVEN_BACK, cashOut).ifPresent(movement ->
                requests.end(cashOut, UNSETTLED, GIVEN_BACK, learnedBy, reason, movement));
    }

    /**
     * The money comes first, then what we say about it. Empty: not booked now; a later round does it again, unless the
     * wallet refused. Then a person has to look, or, when it is a return that it won't book, sees it in the books.
     */
    private Optional<String> booked(Step step, MoneyRequest cashOut) {
        try {
            return Optional.of(post(step, cashOut));
        } catch (ClearNo no) {
            log.error("{}: the wallet won't book {} ({})", cashOut.id(), step, no.code());
            requests.end(cashOut, UNSETTLED, NEEDS_PERSON, null, null, null);
        } catch (NoAnswer e) {
            log.debug("{}: {} is booked in a later round", cashOut.id(), step);
        }
        return Optional.empty();
    }

    /** Not when we know that it was paid: then it is the wallet we wait for. */
    private void giveUp(MoneyRequest cashOut, boolean longEnough) {
        if (longEnough && cashOut.networkAmount() == null && requests.noOutcome(cashOut, HELD)) {
            log.error("{}: no outcome for too long; a person has to look, and we go on asking", cashOut.id());
        }
    }
}
