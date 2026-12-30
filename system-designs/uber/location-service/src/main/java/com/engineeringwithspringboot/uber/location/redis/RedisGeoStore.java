package com.engineeringwithspringboot.uber.location.redis;

import com.engineeringwithspringboot.uber.location.LocationProperties;
import com.engineeringwithspringboot.uber.location.LocationProperties.Availability;
import com.engineeringwithspringboot.uber.location.LocationProperties.Expiry;
import com.engineeringwithspringboot.uber.location.LocationStore;
import com.engineeringwithspringboot.uber.location.shard.Sharding;
import com.engineeringwithspringboot.uber.location.shard.Sharding.Slot;
import io.lettuce.core.LettuceFutures;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ScriptOutputType;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;

/**
 * Positions in memory. A region's drivers are a GEO key (a sorted set of 52-bit geohashes), with a second sorted set for
 * when each was last seen. What is known about one driver (their last ping, their region, whether they are on a ride) is
 * a hash of its own, on a shard chosen by the driver, so that it is found wherever they have gone.
 *
 * <p>A ping is two steps on two shards, not one transaction. If a step gets lost the next ping, seconds later, puts it
 * right, and a driver left behind in a region they have left is forgotten there like any silent phone.
 */
public class RedisGeoStore implements LocationStore {

    /** Longer than any ride: a driver whose phone is off is still on their ride when it comes back. */
    private static final Duration KNOWN_FOR = Duration.ofHours(24);
    private static final Duration EMPTY_REGION_KEPT = Duration.ofMinutes(10);

    private record Seen(String driverId, double metres, long at) {
    }

    private final RedisNodes nodes;
    private final Sharding sharding;
    private final InstantSource clock;
    private final LocationProperties properties;
    private final String prefix;
    private final String ping = script("ping");
    private final String busy = script("busy");
    private final String index = script("index");
    private final String remove = script("remove");
    private final String search = script("search");

    public RedisGeoStore(RedisNodes nodes, Sharding sharding, InstantSource clock, LocationProperties properties) {
        this.nodes = nodes;
        this.sharding = sharding;
        this.clock = clock;
        this.properties = properties;
        this.prefix = properties.redis().prefix();
    }

    @Override
    public void ping(Ping at) {
        var region = sharding.region(at.lat(), at.lng());
        long now = clock.millis();
        List<String> before = await(nodes.shard(home(at.driverId())).eval(ping, ScriptOutputType.MULTI,
                new String[] {driver(at.driverId())}, at.session(), String.valueOf(at.seq()), String.valueOf(at.lat()),
                String.valueOf(at.lng()), region, String.valueOf(now), String.valueOf(KNOWN_FOR.toMillis())));
        if (before.isEmpty()) {
            return;                                                      // overtaken by a newer ping
        }
        boolean riding = before.get(1).equals("1") && properties.availability() == Availability.EVENTS;
        if (!riding) {
            index(at.driverId(), region, String.valueOf(at.lat()), String.valueOf(at.lng()), now);
        }
        // After, not before: for a moment they are in two regions (a search counts them once), never in none.
        if (!before.get(0).isEmpty() && (riding || !before.get(0).equals(region))) {
            remove(at.driverId(), before.get(0));
        }
    }

    @Override
    public void busy(String driverId, boolean onRide, long version) {
        List<String> place = await(nodes.shard(home(driverId)).eval(busy, ScriptOutputType.MULTI,
                new String[] {driver(driverId)}, onRide ? "1" : "0", String.valueOf(version),
                String.valueOf(KNOWN_FOR.toMillis())));
        if (place.isEmpty() || place.get(0).isEmpty()) {
            return;                                                      // an old event, or never seen
        }
        if (onRide) {
            remove(driverId, place.get(0));
        } else {
            index(driverId, place.get(0), place.get(1), place.get(2), Long.parseLong(place.get(3)));
        }
    }

    @Override
    public List<Nearby> nearby(double lat, double lng, int radiusMetres, int limit) {
        var byShard = sharding.around(lat, lng, radiusMetres).stream().collect(Collectors.groupingBy(Slot::shard));
        var cutoff = properties.expiry() == Expiry.NONE ? ""
                : String.valueOf(clock.millis() - properties.forgetAfter().toMillis());
        var answers = new ArrayList<RedisFuture<List<String>>>();
        byShard.forEach((shard, slots) -> answers.add(nodes.shard(shard).eval(search, ScriptOutputType.MULTI,
                slots.stream().flatMap(slot -> List.of(positions(slot.region()), seen(slot.region())).stream())
                        .toArray(String[]::new),
                String.valueOf(lng), String.valueOf(lat), String.valueOf(radiusMetres), String.valueOf(limit), cutoff)));
        var found = new HashMap<String, Seen>();
        for (var answer : answers) {
            var drivers = await(answer);
            for (int i = 0; i < drivers.size(); i += 3) {
                var driver = new Seen(drivers.get(i), Double.parseDouble(drivers.get(i + 1)),
                        (long) Double.parseDouble(drivers.get(i + 2)));
                found.merge(driver.driverId(), driver, (a, b) -> a.at() >= b.at() ? a : b);
            }
        }
        return found.values().stream().sorted(Comparator.comparingDouble(Seen::metres)).limit(limit)
                .map(d -> new Nearby(d.driverId(), d.metres())).toList();
    }

    private void index(String driverId, String region, String lat, String lng, long at) {
        await(nodes.shard(sharding.slot(driverId, region).shard()).eval(index, ScriptOutputType.STATUS,
                new String[] {positions(region), seen(region)}, driverId, lng, lat, String.valueOf(at),
                String.valueOf(EMPTY_REGION_KEPT.toMillis())));
    }

    private void remove(String driverId, String region) {
        await(nodes.shard(sharding.slot(driverId, region).shard()).eval(remove, ScriptOutputType.STATUS,
                new String[] {positions(region), seen(region)}, driverId));
    }

    private int home(String driverId) {
        return Sharding.hash(driverId, nodes.count());
    }

    private String driver(String driverId) {
        return prefix + "driver:" + driverId;
    }

    private String positions(String region) {
        return prefix + "region:" + region + ":positions";
    }

    private String seen(String region) {
        return prefix + "region:" + region + ":seen";
    }

    private <T> T await(RedisFuture<T> answer) {
        return LettuceFutures.awaitOrCancel(answer, nodes.timeout().toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    private static String script(String name) {
        try {
            return new ClassPathResource("location-service/" + name + ".lua").getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        nodes.close();
    }
}
