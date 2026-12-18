package com.engineeringwithspringboot.showcase.scalingreads.app.pages;

import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading.By;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading.Found;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading.From;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading.Stored;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.DatabaseTurns;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.NotFound;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Reads a product's page. From Redis if one of its copies has it: one command, no database connection and no
 * transaction, so cached pages outlive a database that is gone. Otherwise one reader rebuilds it from Postgres, for
 * everybody who is waiting, in this instance ({@link Rebuilds}) and in the others (the product's turn in Redis).
 */
@Component
public class ProductPages {

    static final Duration WAIT_FOR_OTHERS = Duration.ofSeconds(1);
    private static final Duration LOOK_AGAIN = Duration.ofMillis(25);

    private record Rebuilt(ProductPage page, By by, Stored stored, long newest) {

        Rebuilt(ProductPage page, By by, Stored stored) {
            this(page, by, stored, page.version());
        }
    }

    private final Copies copies;
    private final RedisGate gate;
    private final PageQuery query;
    private final DatabaseTurns database;
    private final Map<From, Counter> read = new EnumMap<>(From.class);
    private final Counter outdated;
    private final Rebuilds<Rebuilt> rebuilds = new Rebuilds<>();

    public ProductPages(Copies copies, RedisGate gate, PageQuery query, DatabaseTurns database, MeterRegistry meters) {
        this.copies = copies;
        this.gate = gate;
        this.query = query;
        this.database = database;
        for (var from : From.values()) {                 // up front, so that "none" reads as 0
            read.put(from, meters.counter("thistlewick.pages.read", "from", from.name().toLowerCase(Locale.ROOT)));
        }
        this.outdated = meters.counter("thistlewick.pages.outdated");
        Gauge.builder("thistlewick.pages.rebuilding", rebuilds::running).description("products being rebuilt right now")
                .register(meters);
    }

    public Reading read(long product) {
        int copy = gate.isOpen() ? Copies.any() : 0;
        var found = Found.REDIS_AWAY;
        if (copy > 0) {
            try {
                var there = copies.read(product, copy);
                if (there != null && there.page() != null) {
                    return counted(new Reading(there.page(), From.CACHE, copy, Found.PAGE, By.NOBODY, 0, Stored.NOT_NEEDED,
                            there.version()));
                }
                found = there == null ? Found.NOTHING : Found.MARK;
            } catch (RedisGate.Away e) {
                copy = 0;
            }
        }
        int asked = copy;
        var outcome = database.inRoom(() -> rebuilds.joinOrStart(product,
                door -> rebuild(product, asked == 0 ? Copies.any() : asked, door)));
        var rebuilt = outcome.value();
        var by = outcome.mine() ? rebuilt.by() : By.ANOTHER_READER;
        return counted(by == By.NOBODY
                ? new Reading(rebuilt.page(), From.REBUILT, copy, found, by, 1, rebuilt.stored(),
                        rebuilt.newest())
                : new Reading(rebuilt.page(), From.WAITED, copy, found, by, 0, Stored.NOT_NEEDED,
                        rebuilt.page().version()));
    }

    /**
     * Closes the door first: whoever comes from now on might know of a change this rebuild won't see. Then takes the
     * product's turn and looks at the copy once more; what lies there was good enough for everybody who waits, since
     * a change that was answered before they asked has marked it. Only then is Postgres asked, and only for that a turn at
     * the database is taken: whoever waits for another instance is in nobody's way there.
     */
    private Rebuilt rebuild(long product, int copy, Runnable door) {
        door.run();
        var losses = gate.losses();
        if (!gate.isOpen()) {
            return new Rebuilt(fromPostgres(product), By.NOBODY, Stored.REDIS_AWAY);
        }
        var turn = new Turn(product, UUID.randomUUID().toString());
        try {
            var looked = lookAgain(turn, copy);
            if (looked.page() != null) {
                // Found although this reader missed a moment ago: somebody's rebuild ended in between.
                return new Rebuilt(looked.page(), looked.page().builtBy().equals(query.instance()) ? By.ANOTHER_READER
                        : By.ANOTHER_INSTANCE, Stored.NOT_NEEDED);
            }
            var page = fromPostgres(product);
            return looked.redisAway() ? new Rebuilt(page, By.NOBODY, Stored.REDIS_AWAY) : store(page, looked.began(), losses);
        } finally {
            turn.giveBack();
        }
    }

    /** @param began Redis's time when there was still no page: the rebuild begins now */
    private record Looked(ProductPage page, long began, boolean redisAway) {
    }

    /** Takes the product's turn and looks at the copy; while somebody else has the turn, again and again, for a second. */
    private Looked lookAgain(Turn turn, int copy) {
        try {
            var until = System.nanoTime() + WAIT_FOR_OTHERS.toNanos();
            while (true) {
                turn.take();
                var there = copies.read(turn.product, copy);
                if (there != null && there.page() != null) {
                    return new Looked(there.page(), 0, false);
                }
                if (turn.mine || System.nanoTime() > until) {
                    return new Looked(null, copies.now(), false);      // a turn whose holder died is worth this much waiting, no more
                }
                pause();
            }
        } catch (RedisGate.Away e) {
            return new Looked(null, 0, true);          // goes on without Redis
        }
    }

    /** One instance at a time rebuilds a product. Always given back, whether or not there was anything to rebuild. */
    private final class Turn {

        private final long product;
        private final String token;
        private boolean mine;

        Turn(long product, String token) {
            this.product = product;
            this.token = token;
        }

        void take() {
            mine = mine || copies.takeTurn(product, token);
        }

        void giveBack() {
            if (mine && gate.isOpen()) {
                try {
                    copies.giveBack(product, token);
                } catch (RedisGate.Away e) {
                    // it runs out by itself
                }
            }
        }
    }

    private ProductPage fromPostgres(long product) {
        return database.turn(() -> query.read(product)).orElseThrow(() -> new NotFound("no product " + product));
    }

    private Rebuilt store(ProductPage page, long began, long losses) {
        try {
            var newest = copies.store(page, began, losses);
            if (newest == Copies.TOO_LATE) {
                outdated.increment();
                return new Rebuilt(page, By.NOBODY, Stored.TOOK_TOO_LONG);
            }
            if (newest > page.version()) {
                outdated.increment();
                return new Rebuilt(page, By.NOBODY, Stored.NEWER_VERSION_EXISTS, newest);
            }
            return new Rebuilt(page, By.NOBODY, Stored.IN_EVERY_COPY);
        } catch (RedisGate.Away e) {
            return new Rebuilt(page, By.NOBODY, Stored.REDIS_AWAY);
        }
    }

    private Reading counted(Reading reading) {
        read.get(reading.from()).increment();
        return reading;
    }

    private static void pause() {
        try {
            Thread.sleep(LOOK_AGAIN);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while another instance rebuilds", e);
        }
    }
}
