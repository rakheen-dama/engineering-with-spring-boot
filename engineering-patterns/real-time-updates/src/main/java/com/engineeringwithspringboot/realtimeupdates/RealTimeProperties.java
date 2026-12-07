package com.engineeringwithspringboot.realtimeupdates;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** The module's knobs. Defaults and comments live in application.yaml. */
@ConfigurationProperties("realtime")
public record RealTimeProperties(
        @DefaultValue("in-process") String fanout,
        @DefaultValue("25s") Duration longPollTimeout,
        @DefaultValue("60s") Duration sseTimeout,
        @DefaultValue Heartbeat heartbeat,
        @DefaultValue Membership membership,
        @DefaultValue("100") int ringVnodes) {

    public record Heartbeat(@DefaultValue("5s") Duration interval, @DefaultValue("15s") Duration timeout) {}

    public record Membership(@DefaultValue("1s") Duration interval, @DefaultValue("3s") Duration ttl) {}
}
