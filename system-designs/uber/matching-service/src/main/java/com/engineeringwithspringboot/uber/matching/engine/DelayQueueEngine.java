package com.engineeringwithspringboot.uber.matching.engine;

import com.engineeringwithspringboot.uber.matching.MatchRedis;
import com.engineeringwithspringboot.uber.matching.MatchingProperties.Rules;
import com.engineeringwithspringboot.uber.matching.RideRequest;
import com.engineeringwithspringboot.uber.matching.step.Candidate;
import com.engineeringwithspringboot.uber.matching.step.Hunt;
import com.engineeringwithspringboot.uber.matching.step.Steps;
import com.engineeringwithspringboot.uber.matching.step.Steps.OfferResult;
import io.lettuce.core.RedisException;
import io.lettuce.core.ScriptOutputType;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The search as a chain of messages. With every offer goes a message that comes back when the window ends: "ride r,
 * turn n: time is up". Between the messages nothing runs, and any instance can take the next one. Redis plays the queue
 * here (a sorted set by due time); SQS has it built in, up to 15 minutes.
 *
 * <p>A message can't be taken back when the driver answers early, so it arrives all the same.
 * <ul>
 *   <li>{@code delay-queue-naive} ❌ asks what the source suggests: is the ride still without a driver? Then ask the
 *       next one. But after a decline the next one has been asked already, a second ago: now two drivers look at the
 *       same ride.</li>
 *   <li>{@code delay-queue} asks whether the turn the message is about is still the current one.</li>
 * </ul>
 */
public class DelayQueueEngine implements Engine, SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(DelayQueueEngine.class);
    private static final Duration POLL = Duration.ofMillis(50);
    /** A turn's work takes less than this; if the instance dies in the middle, the message is due again after it. */
    private static final Duration MESSAGE_OURS = Duration.ofSeconds(10);

    private final Steps steps;
    private final Rules rules;
    private final MatchRedis redis;
    private final JsonMapper json;
    private final String check;
    private final String due = MatchRedis.script("due");
    private final String advance = MatchRedis.script("advance");
    private final ExecutorService turns = Executors.newVirtualThreadPerTaskExecutor();
    private volatile Thread poller;

    public DelayQueueEngine(Steps steps, Rules rules, MatchRedis redis, JsonMapper json, boolean checked) {
        this.steps = steps;
        this.rules = rules;
        this.redis = redis;
        this.json = json;
        this.check = checked ? "checked" : "naive";
    }

    @Override
    public void start(RideRequest ride) {
        redis.commands().hsetnx(state(ride.rideId()), "ride", json.writeValueAsString(ride));
        redis.commands().hsetnx(state(ride.rideId()), "turn", "0");
        redis.commands().zadd(queue(), System.currentTimeMillis(), ride.rideId() + "|0");
    }

    @Override
    public void declined(UUID rideId, UUID offerId) {
        var state = redis.commands().hgetall(state(rideId));
        if (offerId.toString().equals(state.get("offer"))) {
            next(rideId, state.get("turn"), "answer");        // the turn's message stays in the queue
        }
    }

    @Override
    public void closed(UUID rideId) {
        redis.commands().del(state(rideId), asked(rideId));
    }

    private void poll() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                long now = System.currentTimeMillis();
                List<String> messages = redis.commands().eval(due, ScriptOutputType.MULTI, new String[] {queue()},
                        String.valueOf(now), String.valueOf(now + MESSAGE_OURS.toMillis()));
                for (var message : messages) {
                    var parts = message.split("\\|");
                    turns.execute(() -> next(UUID.fromString(parts[0]), parts[1], "message"));
                }
                Thread.sleep(POLL);
            } catch (InterruptedException e) {
                return;
            } catch (RedisException e) {
                log.warn("the delay queue can't be read: {}", e.toString());
            }
        }
    }

    /** The turn is over, by an answer or by its message. */
    private void next(UUID rideId, String endedTurn, String endedBy) {
        try {
            Long turn = redis.commands().eval(advance, ScriptOutputType.INTEGER,
                    new String[] {state(rideId), queue()}, rideId.toString(), endedTurn, check,
                    String.valueOf(System.currentTimeMillis() + MESSAGE_OURS.toMillis()), endedBy);
            if (turn > 0) {
                take(rideId, turn);
            }
        } catch (RedisException | RestClientException e) {
            log.warn("a turn of ride {} failed; its message is due again soon: {}", rideId, e.toString());
        }
    }

    private void take(UUID rideId, long turn) {
        Map<String, String> state = redis.commands().hgetall(state(rideId));
        if (!state.containsKey("ride")) {
            return;                                                          // closed meanwhile
        }
        var ride = json.readValue(state.get("ride"), RideRequest.class);
        long left = ride.matchBy().toEpochMilli() - System.currentTimeMillis();
        if (left <= 0) {
            steps.giveUp(rideId);
            closed(rideId);
            return;
        }
        var hunt = new Hunt(rules, redis.commands().smembers(asked(rideId)),
                Integer.parseInt(state.getOrDefault("radius", String.valueOf(rules.radiusMetres()))));
        long window = Math.min(rules.offerWindowMillis(), left);
        if (state.containsKey("pending")) {
            // The last turn ended in the middle of an offer: the call failed, or the instance died. Nobody knows whether
            // the driver was asked, so the same offer is made again. If it had been made, ride-service says so.
            var pending = state.get("pending").split("\\|", 2);
            var offerId = UUID.fromString(pending[0]);
            var result = offer(ride, turn, offerId, pending[1], window, hunt);
            if (result == OfferResult.RIDE_CLOSED || result == OfferResult.OFFERED && steps.outcome(offerId) == null) {
                return;
            }
        }
        for (var candidates = hunt.fresh(nearby(ride, hunt)); !candidates.isEmpty();
             candidates = hunt.fresh(nearby(ride, hunt))) {          // all of them busy: the next ones, at once
            for (var candidate : candidates) {
                if (offer(ride, turn, UUID.randomUUID(), candidate.driverId(), window, hunt) != OfferResult.DRIVER_BUSY) {
                    return;
                }
            }
        }
        if (!rules.keepLooking()) {
            steps.giveUp(rideId);
            closed(rideId);
            return;
        }
        hunt.nobody();
        redis.commands().hset(state(rideId), "radius", String.valueOf(hunt.radius()));
        again(rideId, turn, rules.retryMillis());
    }

    private OfferResult offer(RideRequest ride, long turn, UUID offerId, String driverId, long window, Hunt hunt) {
        var rideId = ride.rideId();
        // Written down before the driver is asked: they may say no at once, and the call may fail halfway.
        redis.commands().hset(state(rideId), Map.of("offer", offerId.toString(), "pending", offerId + "|" + driverId));
        var result = steps.offer(ride, offerId, driverId, window);
        if (result == OfferResult.RIDE_CLOSED) {
            closed(rideId);
            return result;
        }
        if (result == OfferResult.OFFERED) {
            hunt.asked(driverId);
            redis.commands().sadd(asked(rideId), driverId);
            again(rideId, turn, window);
        } else {
            hunt.busy(driverId);
        }
        redis.commands().hdel(state(rideId), "pending");
        return result;
    }

    private void again(UUID rideId, long turn, long inMillis) {
        redis.commands().zadd(queue(), System.currentTimeMillis() + inMillis, rideId + "|" + turn);
    }

    private List<Candidate> nearby(RideRequest ride, Hunt hunt) {
        try {
            return steps.nearby(ride, hunt.radius(), hunt.limit()).drivers();
        } catch (RestClientException e) {
            log.warn("location-service did not answer: {}", e.toString());
            return List.of();
        }
    }

    private String queue() {
        return redis.key("due");
    }

    private String state(UUID rideId) {
        return redis.key("ride:" + rideId);
    }

    private String asked(UUID rideId) {
        return redis.key("ride:" + rideId + ":asked");
    }

    @Override
    public void start() {
        poller = Thread.ofPlatform().name("delay-queue").daemon().start(this::poll);
    }

    @Override
    public void stop() {
        poller.interrupt();
        poller = null;
        turns.shutdownNow();
    }

    @Override
    public boolean isRunning() {
        return poller != null;
    }
}
