package com.engineeringwithspringboot.uber.city.ping;

import java.time.Duration;

/**
 * Episode 4: when a phone says where it is. It looks at itself every second (that costs the network nothing) and
 * decides whether anybody has to know.
 */
public interface PingPolicy {

    /**
     * @param since  time since the last ping
     * @param off    how far the driver is now from where the last ping put them, in metres
     * @param inNext how much further they may get before it looks again
     */
    boolean due(Duration since, double off, double inNext);
}
