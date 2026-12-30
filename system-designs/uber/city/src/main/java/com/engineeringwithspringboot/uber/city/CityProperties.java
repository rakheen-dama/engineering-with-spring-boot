package com.engineeringwithspringboot.uber.city;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where the phones call, episode 4's option, and how the simulated drivers behave. */
@ConfigurationProperties("city")
public record CityProperties(URI gatewayUrl, Pings pings, Duration pingEvery, int pingMetres, Duration heartbeat,
                             boolean autoDrive, Duration thinkTime) {

    /** Episode 4: when a phone says where it is. */
    public enum Pings { FIXED, DISTANCE_ONLY, ADAPTIVE }
}
