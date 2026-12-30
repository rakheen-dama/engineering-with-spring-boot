package com.engineeringwithspringboot.showcase.uber.location.drivers;

import com.engineeringwithspringboot.showcase.uber.location.drivers.Search.Asked;
import com.engineeringwithspringboot.showcase.uber.location.redis.Redis;
import com.engineeringwithspringboot.showcase.uber.location.redis.RedisServers;
import com.engineeringwithspringboot.showcase.uber.location.redis.Script;
import com.engineeringwithspringboot.showcase.uber.location.regions.Place;
import com.engineeringwithspringboot.showcase.uber.location.regions.Shards;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * The keys and scripts of contracts/redis.md, each script on the one server that has its keys. What they promise when they overtake
 * each other is written there. A script that got no answer throws {@link Redis.Away}.
 */
@Component
class Positions {

    static final Duration FORGOTTEN_AFTER = Duration.ofSeconds(30);

    /** Longer than any ride: a driver whose phone is off is still on their ride when it comes back. */
    private static final String KNOWN_FOR = millis(Duration.ofHours(24));
    private static final String REGION_KEPT = millis(Duration.ofMinutes(10));
    private static final String GONE_FOR = millis(Duration.ofSeconds(30));

    private static final Script PING = Script.named("ping");
    private static final Script INDEX = Script.named("index");
    private static final Script REMOVE = Script.named("remove");
    private static final Script BUSY = Script.named("busy");
    private static final Script OFF = Script.named("off");
    private static final Script GONE = Script.named("gone");
    private static final Script SEARCH = Script.named("search");

    /** What was known when a ping was taken. */
    record Before(Optional<String> region, boolean busy) {
    }

    /** Where a driver is, in the session that said so. */
    record Whereabouts(String region, Place place, long at, String session) {
    }

    private final RedisServers servers;

    Positions(RedisServers servers) {
        this.servers = servers;
    }

    int shard(String key) {
        return Shards.of(key, shards());
    }

    int shards() {
        return servers.all().size();
    }

    /** Empty: refused, because a newer ping was here first or the session has ended. */
    Optional<Before> ping(String driver, String session, long seq, Place place, String region, long at) {
        var before = server(driver).run(PING, List.of(driver(driver)), List.of(session, Long.toString(seq), Double.toString(place.lat()),
                Double.toString(place.lng()), region, Long.toString(at), KNOWN_FOR));
        return before.isEmpty() ? Optional.empty()
                : Optional.of(new Before(Optional.of(before.get(0)).filter(r -> !r.isEmpty()), before.get(1).equals("1")));
    }

    void index(String driver, Whereabouts now) {
        server(now.region()).run(INDEX, List.of(positions(now.region()), seen(now.region()), gone(driver)), List.of(driver, now.session(),
                Double.toString(now.place().lng()), Double.toString(now.place().lat()), Long.toString(now.at()), REGION_KEPT));
    }

    void remove(String driver, String region) {
        remove(driver, region, "");
    }

    void removeIfSeenBefore(String driver, String region, long before) {
        remove(driver, region, Long.toString(before));
    }

    private void remove(String driver, String region, String before) {
        server(region).run(REMOVE, List.of(positions(region), seen(region)), List.of(driver, before));
    }

    /** Empty: an old event, or nobody knows where they are. */
    Optional<Whereabouts> busy(String driver, boolean busy, long version) {
        var known = server(driver).run(BUSY, List.of(driver(driver)), List.of(busy ? "1" : "0", Long.toString(version), KNOWN_FOR));
        return known.isEmpty() || known.get(0).isEmpty() ? Optional.empty()
                : Optional.of(new Whereabouts(known.get(0), new Place(Double.parseDouble(known.get(1)), Double.parseDouble(known.get(2))),
                        Long.parseLong(known.get(3)), known.get(4)));
    }

    /** The region that the driver has to be taken out of, if any. */
    Optional<String> off(String driver, String session) {
        return server(driver).run(OFF, List.of(driver(driver)), List.of(session, KNOWN_FOR)).stream().findFirst();
    }

    void gone(String driver, String session, String region) {
        server(region).run(GONE, List.of(positions(region), seen(region), gone(driver)), List.of(driver, session, GONE_FOR));
    }

    /** @param regions all on this shard */
    List<Seen> search(int shard, List<Asked> regions, Place centre, int radiusMetres, int limit, Instant now) {
        var keys = regions.stream().map(Asked::region).flatMap(region -> List.of(positions(region), seen(region)).stream()).toList();
        var answer = servers.all().get(shard).run(SEARCH, keys, List.of(Double.toString(centre.lng()), Double.toString(centre.lat()),
                Integer.toString(radiusMetres), Integer.toString(limit), Long.toString(now.minus(FORGOTTEN_AFTER).toEpochMilli())));
        var found = new ArrayList<Seen>();
        for (int i = 0; i < answer.size(); i += 5) {
            found.add(new Seen(answer.get(i), Double.parseDouble(answer.get(i + 1)), Double.parseDouble(answer.get(i + 3)),
                    Double.parseDouble(answer.get(i + 2)), (long) Double.parseDouble(answer.get(i + 4))));
        }
        return found;
    }

    Optional<Position> of(String driver) {
        var known = server(driver).ask(redis -> redis.hmget(driver(driver), "lat", "lng", "at"));
        return known.stream().allMatch(field -> field.hasValue())
                ? Optional.of(new Position(Double.parseDouble(known.get(0).getValue()), Double.parseDouble(known.get(1).getValue()),
                        Instant.ofEpochMilli(Long.parseLong(known.get(2).getValue()))))
                : Optional.empty();
    }

    private Redis server(String key) {
        return servers.all().get(shard(key));
    }

    private static String driver(String driver) {
        return "geo:driver:" + driver;
    }

    private static String gone(String driver) {
        return "geo:gone:" + driver;
    }

    private static String positions(String region) {
        return "geo:region:" + region + ":positions";
    }

    private static String seen(String region) {
        return "geo:region:" + region + ":seen";
    }

    private static String millis(Duration duration) {
        return Long.toString(duration.toMillis());
    }
}
