package com.engineeringwithspringboot.showcase.youtube.video.redis;

import io.lettuce.core.RedisChannelHandler;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisConnectionStateListener;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisLoadingException;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Whether Redis is asked at all. One answer that fails or is late, or a lost connection, closes the gate: from then on
 * nobody waits for Redis, and clips and positions come from Postgres. Only {@code clips.Reopener} opens it again.
 *
 * <p>Opening takes two steps. A Redis that comes back may still hold clips as they were before it went. So changes are
 * written first ({@link Phase#TAKES_CHANGES}), those of the meantime as well as new ones, and only then is anything read.
 */
@Component
public class RedisGate {

    private static final Logger log = LoggerFactory.getLogger(RedisGate.class);
    private static final long QUIET_AFTER_REFUSAL = 60_000_000_000L;      // ns

    /** Redis didn't do it: it is away, or it refused (it has no memory left, say). */
    public static final class Away extends RuntimeException {
        Away(String why) {
            super("Redis is away: " + why, null, false, false);
        }
    }

    private enum Phase { CLOSED, TAKES_CHANGES, OPEN }

    /** {@code losses}: how often Redis was lost. One more while somebody opens the gate, and it stays closed. */
    private record State(Phase phase, long losses) {
    }

    private final AtomicReference<State> state = new AtomicReference<>(new State(Phase.CLOSED, 0));
    private final AtomicLong lastRefusal = new AtomicLong(System.nanoTime() - QUIET_AFTER_REFUSAL - 1);
    private volatile boolean said;                   // the log knows that it is away

    RedisGate(MeterRegistry meters) {
        Gauge.builder("benchreel.redis.open", () -> isOpen() ? 1 : 0)
                .description("1 while this instance asks Redis").register(meters);
    }

    public boolean isOpen() {
        return state.get().phase() == Phase.OPEN;
    }

    /** Throws {@link Away} at once while the gate is closed. */
    public <T> T ask(Supplier<T> question) {
        if (!isOpen()) {
            throw new Away("nothing is sent until it answers again");
        }
        return send(question);
    }

    /** For a clip that changed: also while the gate is being opened. */
    public <T> T tell(Supplier<T> change) {
        if (state.get().phase() == Phase.CLOSED) {
            throw new Away("nothing is sent until it answers again");
        }
        return send(change);
    }

    /** Whether the gate is open in the end. {@code ping} on a new connection, {@code catchUp} writes what Redis missed. */
    public boolean open(Supplier<Boolean> ping, Runnable catchUp) {
        var before = state.get();
        if (before.phase() == Phase.OPEN) {
            return true;
        }
        if (!Boolean.TRUE.equals(send(ping)) || !move(Phase.TAKES_CHANGES, before.losses())) {
            return false;
        }
        catchUp.run();
        if (!move(Phase.OPEN, before.losses())) {
            return false;
        }
        if (said) {
            said = false;
            log.info("Redis is back");
        }
        return true;
    }

    private boolean move(Phase phase, long losses) {
        var now = state.get();
        return now.losses() == losses && state.compareAndSet(now, new State(phase, losses));
    }

    private <T> T send(Supplier<T> question) {
        try {
            return question.get();
        } catch (DataAccessException | RedisException e) {
            var root = NestedExceptionUtils.getMostSpecificCause(e);
            var why = root.getClass().getSimpleName() + ": " + root.getMessage();
            if (root instanceof RedisCommandExecutionException && !(root instanceof RedisLoadingException)) {
                refused(why);                        // it answers, so there is no reason to stop asking
            } else {
                lose(why);
            }
            throw new Away(why);
        }
    }

    private void lose(String why) {
        state.getAndUpdate(now -> new State(Phase.CLOSED, now.losses() + 1));
        if (!said) {
            said = true;
            log.warn("Redis isn't answering ({}): clips come from Postgres, positions aren't saved", why);
        }
    }

    private void refused(String why) {
        long now = System.nanoTime(), last = lastRefusal.get();
        if (now - last > QUIET_AFTER_REFUSAL && lastRefusal.compareAndSet(last, now)) {
            log.warn("Redis refused ({})", why);
        }
    }

    /** Told by the Redis client, on its own thread. A connection this service has put away itself is no loss. */
    RedisConnectionStateListener listener() {
        return new RedisConnectionStateListener() {
            @Override
            public void onRedisDisconnected(RedisChannelHandler<?, ?> connection) {
                if (!connection.isClosed()) {
                    lose("connection lost");
                }
            }
        };
    }
}
