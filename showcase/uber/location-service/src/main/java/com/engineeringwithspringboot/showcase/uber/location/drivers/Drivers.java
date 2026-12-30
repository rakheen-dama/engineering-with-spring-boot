package com.engineeringwithspringboot.showcase.uber.location.drivers;

import com.engineeringwithspringboot.showcase.uber.location.drivers.Positions.Whereabouts;
import com.engineeringwithspringboot.showcase.uber.location.drivers.Search.Asked;
import com.engineeringwithspringboot.showcase.uber.location.redis.Redis;
import com.engineeringwithspringboot.showcase.uber.location.regions.Place;
import com.engineeringwithspringboot.showcase.uber.location.regions.Regions;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * Where every driver is, and who is free. Each of these is a few scripts on up to three servers, not one transaction; their order
 * is what makes it safe to stop after any of them (contracts/redis.md).
 */
@Service
public class Drivers {

    private final Regions regions;
    private final Positions positions;
    private final InstantSource clock;

    Drivers(Regions regions, Positions positions, InstantSource clock) {
        this.regions = regions;
        this.positions = positions;
        this.clock = clock;
    }

    void ping(String driver, Ping ping) {
        var session = ping.session().toString();
        var region = regions.of(ping.place());
        long at = clock.millis();
        positions.ping(driver, session, ping.seq(), ping.place(), region, at).ifPresent(before -> {
            if (!before.busy()) {
                positions.index(driver, new Whereabouts(region, ping.place(), at, session));
            }
            // After it, not before: for a moment they are in two regions (a search counts them once), never in none.
            before.region().filter(old -> before.busy() || !old.equals(region))
                    .ifPresent(old -> positions.removeIfSeenBefore(driver, old, at));
        });
    }

    void offDuty(String driver, UUID session) {
        positions.off(driver, session.toString()).ifPresent(region -> positions.gone(driver, session.toString(), region));
    }

    /** From ride-service. Who is free again is found at once, and not with their next ping. */
    public void onRide(String driver, boolean busy, long version) {
        positions.busy(driver, busy, version).ifPresent(now -> {
            if (busy) {
                positions.remove(driver, now.region());
            } else {
                positions.index(driver, now);
            }
        });
    }

    Optional<Position> position(String driver) {
        return positions.of(driver);
    }

    /** Asks every region that the circle touches, each server once. One that doesn't answer fails it: a shorter list would be a lie. */
    Search search(Place centre, int radiusMetres, int limit) {
        var asked = regions.touching(centre, radiusMetres).stream().map(region -> new Asked(region, positions.shard(region))).toList();
        var now = clock.instant();
        var latest = new HashMap<String, Seen>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = new ArrayList<Future<List<Seen>>>();
            asked.stream().collect(Collectors.groupingBy(Asked::shard)).forEach((shard, there) ->
                    answers.add(threads.submit(() -> positions.search(shard, there, centre, radiusMetres, limit, now))));
            for (var answer : answers) {
                answer.get().forEach(driver -> latest.merge(driver.driverId(), driver, (a, b) -> a.at() >= b.at() ? a : b));
            }
        } catch (ExecutionException e) {
            throw e.getCause() instanceof Redis.Away away ? away : new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Redis.Away("interrupted");
        }
        return new Search(asked, latest.values().stream()
                .sorted(Comparator.comparingDouble(Seen::metres).thenComparing(Seen::driverId)).limit(limit).toList());
    }

    int shards() {
        return positions.shards();
    }
}
