package com.engineeringwithspringboot.uber.city.ping;

import java.time.Duration;

/**
 * ❌ Only when the driver has moved. Nothing superfluous is sent; and to location-service a parked driver looks exactly
 * like a phone that is switched off, so after 30 seconds they are off the map: the one driver who is waiting for work.
 */
public record DistanceOnlyPings(int metres) implements PingPolicy {

    @Override
    public boolean due(Duration since, double off, double inNext) {
        return off + inNext > metres;
    }
}
