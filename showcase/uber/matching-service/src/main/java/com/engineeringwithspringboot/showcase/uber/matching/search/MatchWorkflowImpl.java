package com.engineeringwithspringboot.showcase.uber.matching.search;

import io.temporal.activity.ActivityOptions;
import io.temporal.activity.LocalActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Asks one driver after the other until the ride is closed or its minute is over. Temporal writes down every step and every timer:
 * if the instance dies while a driver is thinking, another one goes on from there, with the same people asked and the same end of
 * the offer. The rules are in contracts/matching.md, "A search".
 */
public class MatchWorkflowImpl implements MatchWorkflow {

    /** A batch answers soon after its window; if it doesn't, the ride goes on by itself. */
    private static final Duration BATCH_ANSWERS_WITHIN = Duration.ofSeconds(10);

    /** What to do after a driver: the next one of the list, a new look at once, or a pause first. */
    private enum Next { DRIVER, LOOK, PAUSE }

    private final Set<String> declined = new HashSet<>();
    private final Map<String, String> chosen = new HashMap<>();
    private boolean closed;
    private boolean tooLate;

    @Override
    public void match(RideRequest ride, Rules rules) {
        var hunt = new Hunt(rules);
        while (!closed && left(ride.matchBy()).isPositive()) {
            if (nobodyMoreIsAsked(ride, rules)) {
                await(left(ride.matchBy()), () -> closed);
            } else if (round(ride, rules, hunt) == Next.PAUSE) {
                await(rules.pause(), () -> closed);
            }
        }
        if (!closed) {
            try {
                step(Duration.ofSeconds(4), Duration.ofMinutes(1)).giveUp(ride.rideId());
            } catch (ActivityFailure e) {
                // ride-service closes the ride itself
            }
        }
    }

    /** An offer in the last seconds would count as "didn't answer", and nobody can answer that fast. */
    private boolean nobodyMoreIsAsked(RideRequest ride, Rules rules) {
        return tooLate || left(ride.matchBy()).compareTo(rules.leastOffer()) < 0;
    }

    private Next round(RideRequest ride, Rules rules, Hunt hunt) {
        Found found;
        try {
            found = inThisStep().nearby(ride, hunt.radius(), hunt.limit());
        } catch (ActivityFailure e) {
            return Next.PAUSE;                            // location-service can't say: that isn't "nobody"
        }
        var fresh = hunt.fresh(found);
        var drivers = fresh.isEmpty() ? fresh : choose(ride, rules, found.region(), hunt, fresh);
        if (drivers.isEmpty()) {
            hunt.nobody();
            return Next.PAUSE;
        }
        for (var driver : drivers) {
            if (closed || nobodyMoreIsAsked(ride, rules)) {
                return Next.LOOK;
            }
            var next = ask(ride, hunt, driver, found.by(driver));
            if (next != Next.DRIVER) {
                return next;
            }
        }
        return Next.LOOK;
    }

    /**
     * Lets the region's batch choose, together with the other riders of these seconds. The own search only told that somebody is
     * there; if the batch doesn't answer or can't choose, its result is used after all.
     */
    private List<String> choose(RideRequest ride, Rules rules, String region, Hunt hunt, List<String> own) {
        var round = Workflow.randomUUID().toString();
        try {
            inThisStep().joinBatch(region, rules.batchWindow(), new Rider(ride, round, hunt.radius(), hunt.passedOver()));
        } catch (ActivityFailure e) {
            return own;
        }
        var left = left(ride.matchBy());
        await(left.compareTo(BATCH_ANSWERS_WITHIN) < 0 ? left : BATCH_ANSWERS_WITHIN, () -> closed || chosen.containsKey(round));
        if (!chosen.containsKey(round)) {
            return own;
        }
        var driver = chosen.remove(round);
        if (BatchWorkflow.FAILED.equals(driver)) {
            return own;
        }
        return driver == null ? List.of() : List.of(driver);
    }

    private Next ask(RideRequest ride, Hunt hunt, String driver, FoundBy search) {
        var offerId = Workflow.randomUUID();              // the same in a replay
        OfferAnswer answer;
        try {
            answer = step(Duration.ofSeconds(10), left(ride.matchBy())).offer(ride.rideId(), offerId, driver, search);
        } catch (ActivityFailure e) {
            return Next.PAUSE;
        }
        return switch (answer.result()) {
            case OFFERED -> {
                hunt.asked(driver);
                // Until the offer's own end: a slow push costs the rider nothing. Nothing runs meanwhile, the timer is in Temporal.
                await(left(answer.expiresAt()), () -> closed || declined.contains(offerId.toString()));
                yield Next.LOOK;
            }
            case DRIVER_BUSY -> {
                hunt.busy(driver);
                yield Next.DRIVER;
            }
            case NOT_PUSHED -> withdraw(ride, hunt, driver, offerId);
            case OFFER_OPEN -> Next.PAUSE;
            case TOO_LATE -> {
                tooLate = true;
                yield Next.LOOK;
            }
            case RIDE_CLOSED -> {
                closed = true;
                yield Next.LOOK;
            }
        };
    }

    /** Nobody rests for a push that never came. It may have come all the same: then the driver's answer counts. */
    private Next withdraw(RideRequest ride, Hunt hunt, String driver, UUID offerId) {
        OfferState offer;
        try {
            offer = step(Duration.ofSeconds(4), left(ride.matchBy())).withdraw(ride.rideId(), offerId);
        } catch (ActivityFailure e) {
            hunt.asked(driver);                           // the offer ends by itself
            return Next.DRIVER;
        }
        if (offer.outcome() == OfferState.Outcome.ACCEPTED) {
            hunt.asked(driver);
            await(left(offer.expiresAt()), () -> closed);
            return Next.LOOK;
        }
        if (offer.outcome() == OfferState.Outcome.WITHDRAWN && !offer.over()) {
            hunt.busy(driver);                            // may be asked again: the push may be back
        } else {
            hunt.asked(driver);
        }
        return Next.DRIVER;
    }

    /**
     * Local activities: run by the worker that has the workflow now, and written down with its step, instead of being queued
     * through Temporal one by one. For what is short and does no harm twice.
     */
    private static SearchSteps inThisStep() {
        return Workflow.newLocalActivityStub(SearchSteps.class, LocalActivityOptions.newBuilder()
                .setStartToCloseTimeout(Duration.ofSeconds(4))
                .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(1).build()).build());
    }

    /** @param inAll how long it is tried again */
    private static SearchSteps step(Duration oneTry, Duration inAll) {
        return Workflow.newActivityStub(SearchSteps.class, ActivityOptions.newBuilder()
                .setStartToCloseTimeout(oneTry)
                .setScheduleToCloseTimeout(inAll.compareTo(Duration.ofSeconds(1)) < 0 ? Duration.ofSeconds(1) : inAll)
                .setRetryOptions(RetryOptions.newBuilder().setInitialInterval(Duration.ofMillis(200)).setBackoffCoefficient(2)
                        .setMaximumInterval(Duration.ofSeconds(2)).setDoNotRetry(OurMistake.class.getName()).build()).build());
    }

    private static void await(Duration atMost, Supplier<Boolean> condition) {
        if (atMost.isPositive()) {
            Workflow.await(atMost, condition);
        }
    }

    private static Duration left(Instant until) {
        return Duration.ofMillis(until.toEpochMilli() - Workflow.currentTimeMillis());
    }

    @Override
    public void declined(String offerId) {
        declined.add(offerId);
    }

    @Override
    public void closed() {
        closed = true;
    }

    @Override
    public void chosen(String round, String driverId) {
        chosen.put(round, driverId);
    }
}
