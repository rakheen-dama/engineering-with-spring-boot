package com.engineeringwithspringboot.cassandra.channels;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A busy channel's history, made up: created {@code days} before {@code now}, {@code perDay} messages a day of
 * about 130 bytes each, oldest first. Episode 9's contract and the k6 sweep import it.
 */
public final class SyntheticHistory {

    public static List<ChannelMessage> channel(Instant now, int days, int perDay) {
        var created = now.minus(Duration.ofDays(days));
        long channel = Snowflake.at(created);
        var messages = new ArrayList<ChannelMessage>(days * perDay);
        for (int day = 0; day < days; day++) {
            for (int m = 0; m < perDay; m++) {
                var at = created.plus(Duration.ofDays(day)).plusSeconds(1 + (long) m * 86_000 / perDay);
                messages.add(new ChannelMessage(channel, Snowflake.at(at), m % 40,
                        "day %d, message %d: ".formatted(day, m) + "lorem ipsum dolor sit amet ".repeat(4)));
            }
        }
        return messages;
    }

    private SyntheticHistory() {
    }
}
