package com.engineeringwithspringboot.uber.city.ping;

import java.time.Duration;

/**
 * ❌ Every five seconds. A car at a taxi rank says the same thing 720 times an hour, and one on the motorway is 150 m
 * from where it was said to be.
 */
public record FixedPings(Duration every) implements PingPolicy {

    @Override
    public boolean due(Duration since, double off, double inNext) {
        return since.compareTo(every) >= 0;
    }
}
