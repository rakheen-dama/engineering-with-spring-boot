package com.engineeringwithspringboot.uber.city.ping;

import java.time.Duration;

/**
 * When the last ping is about to be too far off, or when it is time to say "still here". The heartbeat has to be shorter
 * than location-service's {@code forget-after}: the two settings belong together, in two different services.
 */
public record AdaptivePings(int metres, Duration heartbeat) implements PingPolicy {

    @Override
    public boolean due(Duration since, double off, double inNext) {
        return off + inNext > metres || since.compareTo(heartbeat) >= 0;
    }
}
