package com.engineeringwithspringboot.uber.matching.engine;

import com.engineeringwithspringboot.uber.matching.MatchingProperties.Rules;
import com.engineeringwithspringboot.uber.matching.RideRequest;
import com.engineeringwithspringboot.uber.matching.step.Candidate;
import com.engineeringwithspringboot.uber.matching.step.Hunt;
import com.engineeringwithspringboot.uber.matching.step.Steps;
import com.engineeringwithspringboot.uber.matching.step.Steps.OfferResult;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.web.client.RestClientException;

/**
 * ❌ The search as anybody would write it first: a loop in a thread, with a pause where the driver thinks. It reads
 * well, and all it knows is on its stack: a deploy in the middle of the pause, and nobody is looking for a driver for
 * this rider any more.
 */
public class ThreadEngine implements Engine, SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ThreadEngine.class);
    private static final Duration LOOK_AT_ANSWER = Duration.ofMillis(100);

    private final Steps steps;
    private final Rules rules;
    private final Set<Thread> searches = ConcurrentHashMap.newKeySet();
    private volatile boolean running;

    public ThreadEngine(Steps steps, Rules rules) {
        this.steps = steps;
        this.rules = rules;
    }

    @Override
    public void start(RideRequest ride) {
        Thread.ofVirtual().name("match-" + ride.rideId()).start(() -> match(ride));
    }

    /** Returns when the ride has a driver, or none will come (episode 6's commit-after-match ❌ waits for it). */
    public void match(RideRequest ride) {
        searches.add(Thread.currentThread());
        try {
            search(ride);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("this instance is going away; the search ends here", e);
        } finally {
            searches.remove(Thread.currentThread());
        }
    }

    private void search(RideRequest ride) throws InterruptedException {
        var hunt = new Hunt(rules);
        while (Instant.now().isBefore(ride.matchBy())) {
            var candidates = hunt.fresh(nearby(ride, hunt));
            for (var candidate : candidates) {
                long window = Math.min(rules.offerWindowMillis(), Duration.between(Instant.now(), ride.matchBy()).toMillis());
                if (window <= 0) {
                    break;
                }
                var offerId = UUID.randomUUID();
                var result = steps.offer(ride, offerId, candidate.driverId(), window);
                if (result == OfferResult.RIDE_CLOSED) {
                    return;
                }
                if (result == OfferResult.OFFERED) {
                    hunt.asked(candidate.driverId());
                    if (answer(offerId).equals("ACCEPTED")) {
                        return;
                    }
                    break;
                }
                hunt.busy(candidate.driverId());
            }
            if (candidates.isEmpty()) {                      // if they were only busy: the next ones, at once
                if (!rules.keepLooking()) {
                    break;
                }
                hunt.nobody();
                Thread.sleep(rules.retryMillis());
            }
        }
        steps.giveUp(ride.rideId());
    }

    private List<Candidate> nearby(RideRequest ride, Hunt hunt) {
        try {
            return steps.nearby(ride, hunt.radius(), hunt.limit()).drivers();
        } catch (RestClientException e) {
            log.warn("location-service did not answer: {}", e.toString());
            return List.of();
        }
    }

    private String answer(UUID offerId) throws InterruptedException {
        while (true) {
            Thread.sleep(LOOK_AT_ANSWER);
            var outcome = steps.outcome(offerId);
            if (outcome != null) {
                return outcome;
            }
        }
    }

    /** It looks at the offer itself. */
    @Override
    public void declined(UUID rideId, UUID offerId) {
    }

    @Override
    public void closed(UUID rideId) {
    }

    @Override
    public void start() {
        running = true;
    }

    /** What a crash or a deploy does: the threads are gone. */
    @Override
    public void stop() {
        running = false;
        searches.forEach(Thread::interrupt);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Stops before the Kafka listeners, which would wait for the searches to end. */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
