package com.engineeringwithspringboot.scalingwrites;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** The module's knobs. Defaults and comments live in application.yaml. */
@ConfigurationProperties("scalingwrites")
public record ScalingWritesProperties(
        @DefaultValue("8") int partitions,
        @DefaultValue Batch batch,
        @DefaultValue Shed shed,
        @DefaultValue HotKey hotKey,
        @DefaultValue Sharding sharding,
        @DefaultValue Live live) {

    public record Batch(@DefaultValue("100") long memoryFlushIntervalMs) {}

    public record Shed(@DefaultValue("200") long softLag, @DefaultValue("600") long hardLag) {}

    public record HotKey(@DefaultValue("100") long thresholdPerSecond, @DefaultValue("8") int slots) {}

    public record Sharding(@DefaultValue("4") int count, @DefaultValue("8") int max) {}

    public record Live(@DefaultValue("4") int broadcastNodes) {}
}
