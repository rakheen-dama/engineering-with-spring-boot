package com.engineeringwithspringboot.uber.matching.workflow;

import com.engineeringwithspringboot.uber.matching.MatchingProperties.Rules;
import com.engineeringwithspringboot.uber.matching.RideRequest;
import com.engineeringwithspringboot.uber.matching.step.Candidate;
import com.engineeringwithspringboot.uber.matching.step.Hunt;
import com.engineeringwithspringboot.uber.matching.step.LocationClient.Found;
import com.engineeringwithspringboot.uber.matching.step.Steps.OfferResult;
import io.temporal.activity.ActivityOptions;
import io.temporal.activity.LocalActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The loop of the ThreadEngine again, and this time it can't be forgotten. Temporal writes down each finished step and
 * each timer; if the instance dies while a driver is thinking, another one goes on from there, with the same people
 * already asked and the same seconds left.
 */
public class MatchWorkflowImpl implements MatchWorkflow {

    /** A batch answers soon after its window ends, a crowd's within seconds; if not, the ride goes on by itself. */
    private static final Duration BATCH_IS_LATE = Duration.ofSeconds(8);

    private final Set<String> declined = new HashSet<>();
    private final Map<String, String> chosen = new HashMap<>();
    private boolean closed;

    @Override
    public void match(RideRequest ride, Rules rules) {
        var hunt = new Hunt(rules);
        while (!closed && left(ride) > 0) {
            var found = nearby(ride, hunt);
            var fresh = found == null ? List.<Candidate>of() : hunt.fresh(found.drivers());
            var candidates = rules.batched() && !fresh.isEmpty() ? choose(ride, rules, found.region(), hunt, fresh) : fresh;
            if (offer(ride, rules, hunt, candidates) || closed) {
                continue;                                 // somebody was asked, and it wasn't a yes
            }
            if (!candidates.isEmpty()) {
                continue;                                 // all of them were busy: the next ones, at once
            }
            if (!rules.keepLooking()) {
                break;
            }
            if (found != null) {
                hunt.nobody();
            }
            Workflow.await(Duration.ofMillis(Math.max(1, Math.min(rules.retryMillis(), left(ride)))), () -> closed);
        }
        if (!closed) {
            untilItWorks().giveUp(ride.rideId());         // changes nothing if somebody has just accepted
        }
    }

    /** Asks the first one who isn't busy and waits for the answer. False if nobody could be asked. */
    private boolean offer(RideRequest ride, Rules rules, Hunt hunt, List<Candidate> candidates) {
        for (var candidate : candidates) {
            long window = Math.min(rules.offerWindowMillis(), left(ride));
            if (closed || window <= 0) {
                return false;
            }
            var offerId = Workflow.randomUUID();
            OfferResult result;
            try {
                result = withinTheDeadline(ride).offer(ride, offerId, candidate.driverId(), window);
            } catch (ActivityFailure e) {
                return false;                             // ride-service didn't answer until the deadline
            }
            switch (result) {
                case RIDE_CLOSED -> {
                    closed = true;
                    return false;
                }
                case DRIVER_BUSY -> hunt.busy(candidate.driverId());
                case OFFERED -> {
                    hunt.asked(candidate.driverId());
                    // Ten seconds for a person, or less. Nothing runs meanwhile: the timer is a row in Temporal.
                    Workflow.await(Duration.ofMillis(window), () -> closed || declined.contains(offerId.toString()));
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Episode 11: lets the region's batch choose, together with the other riders of these seconds. The own search only
     * told that somebody is there, and in which region; if the batch doesn't answer, its result is used after all.
     */
    private List<Candidate> choose(RideRequest ride, Rules rules, String region, Hunt hunt, List<Candidate> own) {
        var round = Workflow.randomUUID().toString();
        try {
            inThisStep(BATCH_IS_LATE).joinBatch(region, rules.batchWindowMillis(),
                    new BatchWorkflow.Rider(ride, round, hunt.radius(), hunt.passedOver()));
        } catch (ActivityFailure e) {
            return own;                                   // no batch to be had: the nearest one, then
        }
        long patience = Math.min(rules.batchWindowMillis() + BATCH_IS_LATE.toMillis(), left(ride));
        boolean answered = Workflow.await(Duration.ofMillis(Math.max(1, patience)),
                () -> closed || chosen.containsKey(round));
        if (!answered || closed) {
            return closed ? List.of() : own;
        }
        var driver = chosen.remove(round);
        if (BatchWorkflow.FAILED.equals(driver)) {
            return own;
        }
        return driver == null ? List.of() : List.of(new Candidate(driver, 0));
    }

    /** Null if location-service can't say: that isn't the same as nobody being there. */
    private Found nearby(RideRequest ride, Hunt hunt) {
        try {
            return inThisStep(Duration.ofSeconds(4)).nearby(ride, hunt.radius(), hunt.limit());
        } catch (ActivityFailure e) {
            return null;
        }
    }

    /**
     * Local activities: run by the worker that has the workflow now, and written down with its step, instead of being
     * queued through Temporal one by one. For what is short and does no harm twice.
     */
    private static MatchActivities inThisStep(Duration atMost) {
        return Workflow.newLocalActivityStub(MatchActivities.class, LocalActivityOptions.newBuilder()
                .setStartToCloseTimeout(atMost)
                .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(1).build()).build());
    }

    private static MatchActivities withinTheDeadline(RideRequest ride) {
        return Workflow.newActivityStub(MatchActivities.class, options(Duration.ofSeconds(10))
                .setScheduleToCloseTimeout(Duration.ofMillis(Math.max(1_000, left(ride)))).build());
    }

    private static MatchActivities untilItWorks() {
        return Workflow.newActivityStub(MatchActivities.class, options(Duration.ofSeconds(10)).build());
    }

    private static ActivityOptions.Builder options(Duration oneAttempt) {
        return ActivityOptions.newBuilder().setStartToCloseTimeout(oneAttempt)
                .setRetryOptions(RetryOptions.newBuilder().setInitialInterval(Duration.ofMillis(200))
                        .setBackoffCoefficient(2).setMaximumInterval(Duration.ofSeconds(2)).build());
    }

    private static long left(RideRequest ride) {
        return ride.matchBy().toEpochMilli() - Workflow.currentTimeMillis();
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
