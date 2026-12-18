package com.engineeringwithspringboot.showcase.contention.app.seats;

import com.engineeringwithspringboot.showcase.contention.app.FrontrowProperties;
import com.engineeringwithspringboot.showcase.contention.app.support.Busy;
import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * Lets a few best-available requests at a time near the database. They take turns on an event's seat locks anyway, so
 * more of them don't get served faster; each would only wait for its turn holding a connection, and a rush would
 * leave none for anybody else. The wait is here instead, before a connection is taken, first come first served. Who
 * doesn't get in soon is told "busy". Per instance, as the connection pool is.
 */
@Component
public class BestAvailableTurns {

    private final Semaphore turns;
    private final Duration patience;

    BestAvailableTurns(FrontrowProperties properties) {
        this.turns = new Semaphore(properties.bestAvailableTurns(), true);
        this.patience = properties.bestAvailableWait();
    }

    public <T> T take(Supplier<T> work) {
        try {
            if (!turns.tryAcquire(patience.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new Busy("no turn for best available within " + patience.toMillis() + " ms");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Busy("interrupted while waiting for a turn");
        }
        try {
            return work.get();
        } finally {
            turns.release();
        }
    }
}
