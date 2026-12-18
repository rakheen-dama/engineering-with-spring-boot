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
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Whether this instance believes what Redis says. One failed or late answer, or a lost connection, closes the gate: from
 * then on pages come from Postgres. It is opened again only by {@code changes.Sweeper}, once Redis answers <em>and</em>
 * every open note has been applied, because a Redis that comes back may still hold the pages from before.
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

    private record State(boolean open, long losses) {
    }

    private final AtomicReference<State> state = new AtomicReference<>(new State(false, 0));
    private final Counter lost;

    RedisGate(MeterRegistry meters) {
        this.lost = meters.counter("thistlewick.cache.lost");
        Gauge.builder("thistlewick.cache.open", () -> isOpen() ? 1 : 0)
                .description("1 while this instance reads pages from Redis").register(meters);
    }

    public boolean isOpen() {
        return state.get().open();
    }

    /** How often Redis has been lost so far. */
    public long losses() {
        return state.get().losses();
    }

    /** Throws {@link Away} unless the gate is open and nothing was lost since {@code losses} was read. */
    void mustBeUnchangedSince(long losses) {
        var now = state.get();
        if (!now.open() || now.losses() != losses) {
            throw new Away("lost since this rebuild began");
        }
    }

    /** Opens the gate, unless Redis was lost again since {@code losses} was read. */
    public boolean open(long losses) {
        var now = state.get();
        if (now.open() || now.losses() != losses || !state.compareAndSet(now, new State(true, losses))) {
            return false;
        }
        log.info("Redis answers and every open note is applied: pages come from the cache");
        return true;
    }

    void lose(String reason) {
        var before = state.getAndUpdate(now -> new State(false, now.losses() + 1));
        lost.increment();
        if (before.open()) {
            log.warn("Redis is away ({}): pages come from Postgres", reason);
        }
    }

    /** Asks Redis something. Any failure closes the gate and is an {@link Away}. */
    <T> T ask(Supplier<T> question) {
        try {
            return question.get();
        } catch (DataAccessException | RedisException e) {
            lose(e.getClass().getSimpleName());
            throw new Away(e);
        }
    }

    /** Told by the Redis client, on its own thread, before it tries to connect again. */
    RedisConnectionStateListener listener() {
        return new RedisConnectionStateListener() {
            @Override
            public void onRedisDisconnected(RedisChannelHandler<?, ?> connection) {
                lose("connection lost");
            }
        };
    }
}
