package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import io.lettuce.core.RedisChannelHandler;
import io.lettuce.core.RedisConnectionStateListener;
import io.lettuce.core.RedisException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Whether this instance believes what Redis says. One failed or late answer, or a lost connection, closes the gate: from
 * then on pages come from Postgres. It is opened again only by {@code changes.Sweeper}, once Redis answers <em>and</em>
 * every open note has been applied, because a Redis that comes back may still hold the pages from before.
 *
 * <p>While the gate is closed nothing is sent to Redis, except by the one who looks whether it is back. Opening takes two
 * steps, so that no change falls in between: first changes may mark their copies again, then every note there is gets
 * applied, and only then are pages read. A change whose commit those notes don't show yet marks its copies itself.
 *
 * <p>Every loss is counted. A rebuild remembers the count it began under and is stored only if it is still the same: a
 * Redis that restarted in between came back empty, without the mark that would have refused an old page.
 */
@Component
public class RedisGate {

    private static final Logger log = LoggerFactory.getLogger(RedisGate.class);

    /** Redis didn't answer, or not in time. Never the reason for an error: whoever sees it goes on without Redis. */
    public static final class Away extends RuntimeException {
        Away(Throwable cause) {
            super("Redis is away: " + cause.getMessage(), cause, false, false);
        }

        Away(String why) {
            super("Redis is away: " + why, null, false, false);
        }
    }

    /** An answer to another question than the one that was asked. */
    static final class MixedUp extends RuntimeException {
        MixedUp(String what) {
            super(what, null, false, false);
        }
    }

    private enum Phase { CLOSED, TAKES_MARKS, OPEN }

    private record State(Phase phase, long losses) {
    }

    private final AtomicReference<State> state = new AtomicReference<>(new State(Phase.CLOSED, 0));
    private final Counter lost;

    RedisGate(MeterRegistry meters) {
        this.lost = meters.counter("thistlewick.cache.lost");
        Gauge.builder("thistlewick.cache.open", () -> isOpen() ? 1 : 0)
                .description("1 while this instance reads pages from Redis").register(meters);
    }

    public boolean isOpen() {
        return state.get().phase() == Phase.OPEN;
    }

    /** Whether changes may be sent to Redis. If not, the change's note is all there is for now. */
    void mustTakeMarks() {
        if (state.get().phase() == Phase.CLOSED) {
            throw new Away("nothing is sent until it answers again");
        }
    }

    /** How often Redis has been lost so far. */
    public long losses() {
        return state.get().losses();
    }

    /** Throws {@link Away} unless the gate is open and nothing was lost since {@code losses} was read. */
    void mustBeUnchangedSince(long losses) {
        var now = state.get();
        if (now.phase() != Phase.OPEN || now.losses() != losses) {
            throw new Away("lost since this rebuild began");
        }
    }

    /** The first step of opening. False if Redis was lost again since {@code losses} was read. */
    public boolean takeMarks(long losses) {
        return move(losses, Phase.TAKES_MARKS);
    }

    /** The second step, once every open note is applied. */
    public void open(long losses) {
        if (move(losses, Phase.OPEN)) {
            log.info("Redis answers and every open note is applied: pages come from the cache");
        }
    }

    private boolean move(long losses, Phase phase) {
        var now = state.get();
        return now.phase() != Phase.OPEN && now.losses() == losses && state.compareAndSet(now, new State(phase, losses));
    }

    void lose(String reason) {
        var before = state.getAndUpdate(now -> new State(Phase.CLOSED, now.losses() + 1));
        lost.increment();
        if (before.phase() == Phase.OPEN) {
            log.warn("Redis is away ({}): pages come from Postgres", reason);
        }
    }

    /**
     * Asks Redis something and makes sense of the answer. Any failure closes the gate and is an {@link Away}, an answer that
     * makes no sense above all: it may belong to another question, and so may every later one on this connection.
     */
    <T> T ask(Supplier<T> question) {
        try {
            return question.get();
        } catch (MixedUp e) {
            log.error("Redis' answers are mixed up: {}", e.getMessage());
            lose("mixed-up answers");
            throw new Away(e);
        } catch (DataAccessException | RedisException | IllegalArgumentException | ClassCastException e) {
            var root = NestedExceptionUtils.getMostSpecificCause(e);
            lose(root.getClass().getSimpleName() + ": " + root.getMessage());
            throw new Away(e);
        }
    }

    /** Told by the Redis client, on its own thread. A connection this app has put away itself is no loss. */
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
