package com.engineeringwithspringboot.showcase.digitalwallet.funding.topups;

import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.CREDITED;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.DECLINED;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.NEEDS_PERSON;
import static com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status.PENDING;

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
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.RequestFacts;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Requests;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Requests.Claim;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Settling;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Started;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Status;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Money in from a card: recorded, then charged, then credited once the network says, when asked, that the charge went
 * through for this amount. Every step has a key of the top-up's own, so a round that was cut off anywhere is done again.
 */
@Component
public class TopUps implements Settling {

    private static final Logger log = LoggerFactory.getLogger(TopUps.class);
    private static final Set<Status> OPEN = Set.of(PENDING);
    /** Where an outcome may still come from: {@link Requests} lets only those out of the second that had none. */
    private static final Set<Status> UNSETTLED = Set.of(PENDING, NEEDS_PERSON);

    private final Requests requests;
    private final PaymentMethods methods;
    private final WalletClient wallet;
    private final NetworkClient network;
    private final RequestFacts facts;

    TopUps(Requests requests, PaymentMethods methods, WalletClient wallet, NetworkClient network, RequestFacts facts) {
        this.requests = requests;
        this.methods = methods;
        this.wallet = wallet;
        this.network = network;
        this.facts = facts;
    }

    @Override
    public Kind kind() {
        return Kind.TOP_UP;
    }

    public Started start(String userId, String key, String methodId, long amount) {
        var earlier = requests.byKey(Kind.TOP_UP, userId, key);
        if (earlier.isPresent()) {
            return repeat(earlier.get(), methodId, amount);
        }
        var accountId = wallet.accountOf(userId);
        var method = methods.usable(userId, methodId, PaymentMethod.CARD);
        var id = requests.add(Kind.TOP_UP, userId, key, accountId, method, amount);
        if (id.isEmpty()) {
            return repeat(requests.byKey(Kind.TOP_UP, userId, key).orElseThrow(), methodId, amount);
        }
        var topUp = requests.get(Kind.TOP_UP, id.get());
        try {
            requests.known(topUp, charge(topUp).id());
        } catch (ClearNo no) {
            requests.end(topUp, OPEN, DECLINED, LearnedBy.ANSWER, no.code(), null);
        } catch (NoAnswer e) {
            return Started.now(topUp, facts.chargeUnanswered(topUp));
        }
        return Started.now(requests.get(Kind.TOP_UP, topUp.id()));
    }

    private static Started repeat(MoneyRequest earlier, String methodId, long amount) {
        earlier.mustBe(methodId, amount);
        return Started.before(earlier);
    }

    private Transfer charge(MoneyRequest topUp) {
        return network.charge(topUp.id(), topUp.amount(), topUp.method().networkId());
    }

    @Override
    public void round(Claim claim) {
        var topUp = claim.request();
        Optional<Transfer> charge;
        try {
            charge = network.find(What.CHARGE, topUp.id());
            if (charge.isEmpty() && topUp.status().open() && !claim.tooOld()) {
                charge = Optional.of(charge(topUp));            // never heard of: again, under the same key
            }
        } catch (ClearNo no) {
            requests.end(topUp, UNSETTLED, DECLINED, LearnedBy.ANSWER, no.code(), null);
            return;
        } catch (NoAnswer e) {
            giveUp(topUp, claim.silent());
            return;
        }
        if (!topUp.unsettled()) {
            requests.rest(topUp);                               // ended; if the network disagrees, the books show it
        } else if (charge.isEmpty()) {
            giveUp(topUp, claim.tooOld());
        } else {
            heard(topUp, charge.get(), claim.learnedBy());
        }
    }

    private void heard(MoneyRequest topUp, Transfer charge, LearnedBy learnedBy) {
        switch (charge.status()) {
            case "succeeded" -> credit(topUp, charge, learnedBy);
            case "failed" -> requests.end(topUp, UNSETTLED, DECLINED, learnedBy, charge.failureCode(), null);
            default -> requests.known(topUp, charge.id());     // still processing, for as long as it takes
        }
    }

    private void credit(MoneyRequest topUp, Transfer charge, LearnedBy learnedBy) {
        requests.moved(topUp, charge.id(), charge.amount());
        requests.step(topUp.id(), "charged");
        if (charge.amount() != topUp.amount()) {
            log.error("{}: the network charged another amount than it was asked to; nothing is credited", topUp.id());
            requests.end(topUp, UNSETTLED, NEEDS_PERSON, learnedBy, null, null);
            return;
        }
        try {
            var movement = wallet.post(Step.TOP_UP, topUp.accountId(), topUp.amount(), topUp.id());
            requests.end(topUp, UNSETTLED, CREDITED, learnedBy, null, movement);
        } catch (ClearNo no) {
            log.error("{}: the wallet won't credit it ({})", topUp.id(), no.code());
            requests.end(topUp, UNSETTLED, NEEDS_PERSON, learnedBy, null, null);
        } catch (NoAnswer e) {
            log.debug("{}: charged, and credited in a later round", topUp.id());
        }
    }

    /** Not when we know that it was charged: then it is the wallet we wait for. */
    private void giveUp(MoneyRequest topUp, boolean longEnough) {
        if (longEnough && topUp.networkAmount() == null && requests.noOutcome(topUp, OPEN)) {
            log.error("{}: no outcome for too long; a person has to look, and we go on asking", topUp.id());
        }
    }
}
