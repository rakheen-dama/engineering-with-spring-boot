package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;

/** loan-counter.yaml's settings, for parts of the service that a test puts together itself. */
public record Settings(List<String> shards, int partitions, String zone, String loans) {

    public static Settings of(List<String> shards) {
        return new Settings(shards, 4, "Europe/London", "loans");
    }

    public Settings partitions(int number) {
        return new Settings(shards, number, zone, loans);
    }

    public Settings zone(String name) {
        return new Settings(shards, partitions, name, loans);
    }

    public Settings loans(String topic) {
        return new Settings(shards, partitions, zone, topic);
    }

    public CounterProperties properties() {
        return new CounterProperties(
                new CounterProperties.Database(shards, "counter", Postgres.PASSWORD, 4, Duration.ofSeconds(2), Duration.ofSeconds(10)),
                new CounterProperties.Topics(loans, loans + ".snapshots", true, partitions, (short) 1, Duration.ofDays(14)),
                ZoneId.of(zone), "", Duration.ofSeconds(1), Duration.ofSeconds(2), 1000, Duration.ofDays(7), Duration.ofMinutes(5),
                Duration.ofDays(8), Duration.ofHours(2), Duration.ofDays(35));
    }
}
