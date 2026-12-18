package com.engineeringwithspringboot.showcase.scalingreads.app.support;

import com.engineeringwithspringboot.showcase.scalingreads.app.ThistlewickProperties;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Two limits in front of Postgres, per instance. The <b>waiting room</b> bounds everybody who needs it for an answer, so
 * that a slow or frozen database can't fill the instance with waiting requests and shut out the pages that come from
 * Redis. The <b>turns</b> bound the reads that are at the database at once; they are fewer than the pool's connections,
 * so a rush of reads can't keep a write, the sweeper or the health check from getting one. Whoever finds the room
 * full, or no turn within a second, is told {@link Busy}.
 */
@Component
public class DatabaseTurns {

    static final Duration PATIENCE = Duration.ofSeconds(1);

    private final Semaphore room;
    private final Semaphore turns;

    DatabaseTurns(ThistlewickProperties properties, MeterRegistry meters) {
        this.room = new Semaphore(properties.waitingRoom());
        this.turns = new Semaphore(properties.readTurns(), true);
        Gauge.builder("thistlewick.database.waiting", () -> properties.waitingRoom() - room.availablePermits())
                .description("requests that need Postgres, waiting or being answered").register(meters);
        Gauge.builder("thistlewick.database.reads", () -> properties.readTurns() - turns.availablePermits())
                .description("reads at Postgres right now").register(meters);
    }

    /** Runs something that needs Postgres, if there is still room. */
    public <T> T inRoom(Supplier<T> work) {
        if (!room.tryAcquire()) {
            throw new Busy("the waiting room for the database is full");
        }
        try {
            return work.get();
        } finally {
            room.release();
        }
    }

    /** Runs a read when it is its turn. */
    public <T> T turn(Supplier<T> read) {
        try {
            if (!turns.tryAcquire(PATIENCE.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new Busy("no turn at the database within " + PATIENCE.toSeconds() + " s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for a turn", e);
        }
        try {
            return read.get();
        } finally {
            turns.release();
        }
    }

    /** A single read: a place in the room, then a turn. */
    public <T> T read(Supplier<T> query) {
        return inRoom(() -> turn(query));
    }
}
