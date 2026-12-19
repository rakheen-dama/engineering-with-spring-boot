package com.engineeringwithspringboot.strava.systemtests.support;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanIterator;
import java.util.Set;
import java.util.function.Function;

/** What Redis itself reports, as the tests' own user. */
public final class Redis {

    /** Commands that aren't work for a reader: this class's own, connection set-up, and "are the boards there". */
    private static final Set<String> NOT_COUNTED = Set.of("info", "hello", "auth", "client", "ping", "exists", "config",
            "command", "select", "scan", "acl");

    private Redis() {
    }

    /** How many commands Redis has run so far, the ones inside scripts included. */
    public static long commands() {
        return with(redis -> redis.info("commandstats").lines()
                .filter(l -> l.startsWith("cmdstat_"))
                .filter(l -> !NOT_COUNTED.contains(l.substring(8, l.indexOf(':')).split("\\|")[0]))
                // cmdstat_zrange:calls=20,usec=...,rejected_calls=0,failed_calls=0
                .mapToLong(l -> Long.parseLong(l.replaceAll("^[^:]+:calls=(\\d+),.*", "$1"))).sum());
    }

    /** Bytes Redis has sent to its clients so far. */
    public static long bytesSent() {
        return with(redis -> redis.info("stats").lines().filter(l -> l.startsWith("total_net_output_bytes:"))
                .mapToLong(l -> Long.parseLong(l.substring(l.indexOf(':') + 1).strip())).findFirst().orElseThrow());
    }

    /** Everything under a prefix is gone, as after a restart without persistence. Returns the number of keys. */
    public static long forget(String prefix) {
        return with(redis -> redis.del(ScanIterator.scan(redis, ScanArgs.Builder.matches(prefix + "*").limit(1000))
                .stream().toArray(String[]::new)));             // at once: the service may be rebuilding already
    }

    public static <T> T with(Function<io.lettuce.core.api.sync.RedisCommands<String, String>, T> work) {
        var client = RedisClient.create(RedisURI.builder(RedisURI.create(Infra.redisUri()))
                .withAuthentication("tests", "tests".toCharArray()).build());
        try (var connection = client.connect()) {
            return work.apply(connection.sync());
        } finally {
            client.shutdown();
        }
    }
}
