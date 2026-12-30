package com.engineeringwithspringboot.uber.systemtests.support;

import com.engineeringwithspringboot.uber.city.Place;
import io.lettuce.core.GeoArgs;
import io.lettuce.core.GeoSearch;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanIterator;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Function;

/** What the Redis servers report, as the tests' own user. */
public final class Redis {

    private Redis() {
    }

    /** Everything under a prefix is gone, on every server, as after a restart without persistence. */
    public static void forget(String prefix) {
        for (int node = 0; node < Infra.REDIS_NODES; node++) {
            with(node, redis -> {
                var keys = ScanIterator.scan(redis, ScanArgs.Builder.matches(prefix + "*").limit(1000)).stream()
                        .toArray(String[]::new);
                return keys.length == 0 ? 0 : redis.del(keys);
            });
        }
    }

    /** How often a command has run on a server, scripts' own calls included. */
    public static long calls(int node, String command) {
        return with(node, redis -> redis.info("commandstats").lines()
                .filter(l -> l.startsWith("cmdstat_" + command + ":"))
                // cmdstat_geosearch:calls=20,usec=...,rejected_calls=0,failed_calls=0
                .mapToLong(l -> Long.parseLong(l.replaceAll("^[^:]+:calls=(\\d+),.*", "$1"))).sum());
    }

    /** How often a command has run on all servers together. */
    public static long calls(String command) {
        long calls = 0;
        for (int node = 0; node < Infra.REDIS_NODES; node++) {
            calls += calls(node, command);
        }
        return calls;
    }

    /** Microseconds Redis spends on "the nearest ten", by its own account: so many drivers in the circle, others anywhere but there. */
    public static double geoSearchMicros(Place centre, int radius, int drivers, int others, boolean any) {
        var random = new Random(drivers);
        return with(0, redis -> {
            var key = "tests:geo";
            redis.del(key);
            int all = drivers + others;
            for (int from = 0; from < all; from += 1_000) {
                var args = new ArrayList<Object>();
                for (int i = from; i < Math.min(all, from + 1_000); i++) {
                    double angle = random.nextDouble(2 * Math.PI);
                    double metres = i < drivers ? 0.99 * radius * Math.sqrt(random.nextDouble())
                            : radius * random.nextDouble(2, 200);
                    var at = centre.plus(metres * Math.cos(angle), metres * Math.sin(angle));
                    args.addAll(List.of(at.lng(), at.lat(), "d" + i));
                }
                redis.geoadd(key, args.toArray());
            }
            redis.configResetstat();
            var ten = new GeoArgs().asc().withCount(10, any);
            for (int i = 0; i < 100; i++) {
                redis.geosearch(key, GeoSearch.fromCoordinates(centre.lng(), centre.lat()),
                        GeoSearch.byRadius(radius, GeoArgs.Unit.m), ten);
            }
            redis.del(key);
            // cmdstat_geosearch:calls=100,usec=1234,usec_per_call=12.34,...
            return redis.info("commandstats").lines().filter(l -> l.startsWith("cmdstat_geosearch:")).findFirst()
                    .map(l -> Double.parseDouble(l.replaceAll(".*usec_per_call=([0-9.]+).*", "$1"))).orElseThrow();
        });
    }

    private static <T> T with(int node, Function<RedisCommands<String, String>, T> work) {
        var client = RedisClient.create(RedisURI.builder(RedisURI.create(Infra.redis(node)))
                .withAuthentication("tests", "tests".toCharArray()).build());
        try (var connection = client.connect()) {
            return work.apply(connection.sync());
        } finally {
            client.shutdown();
        }
    }
}
