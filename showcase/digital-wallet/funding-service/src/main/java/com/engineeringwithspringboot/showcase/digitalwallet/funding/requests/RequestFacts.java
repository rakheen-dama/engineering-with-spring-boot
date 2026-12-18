package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Fact;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Money;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** What we are doing about a top-up or cash-out, for the "Behind the scenes" panel. */
@Component
public class RequestFacts {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    private final FundingProperties.Network network;

    RequestFacts(FundingProperties properties) {
        this.network = properties.network();
    }

    public List<Fact> of(MoneyRequest request) {
        var facts = new ArrayList<Fact>();
        if (request.status() == Status.UNCONFIRMED) {
            facts.add(new Fact("no-answer", "no answer after %d s: %s stays on hold, asking again at %s".formatted(
                    network.payoutTimeout().toSeconds(), Money.text(request.amount()), time(request.nextCheckAt()))));
        }
        if (request.status() == Status.REQUESTED) {
            facts.add(new Fact("asking", "the wallet hasn't confirmed the hold yet; asking it again at "
                    + time(request.nextCheckAt())));
        } else if (request.unsettled()) {
            facts.add(new Fact("asking", "asking the network again at %s (question %d)".formatted(
                    time(request.nextCheckAt()), request.questions() + 1)));
        }
        if (request.learnedBy() != null) {
            facts.add(new Fact("learned", switch (LearnedBy.valueOf(request.learnedBy().toUpperCase(Locale.ROOT))) {
                case EVENT -> "outcome learned from an event, then asked to be sure";
                case LOOKUP -> "outcome learned by lookup; no event had come";
                case ANSWER -> "outcome learned from the network's answer to the request: a clear no";
            }));
        }
        return facts;
    }

    /** A charge that wasn't answered leaves no mark on its top-up, so only the request itself can say so. */
    public Fact chargeUnanswered(MoneyRequest topUp) {
        return new Fact("no-answer", "no answer after %d s, twice: nothing is credited yet, asking again at %s".formatted(
                network.chargeTimeout().toSeconds(), time(topUp.nextCheckAt())));
    }

    private static String time(Instant at) {
        return at == null ? "the next round" : TIME.format(at);
    }
}
