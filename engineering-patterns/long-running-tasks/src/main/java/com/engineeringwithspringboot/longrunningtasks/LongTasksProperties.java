package com.engineeringwithspringboot.longrunningtasks;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** The module's knobs. Defaults and comments live in application.yaml. */
@ConfigurationProperties("longtasks")
public record LongTasksProperties(
        @DefaultValue Render render,
        @DefaultValue Workers workers,
        @DefaultValue("10s") Duration lease,
        @DefaultValue("3s") Duration heartbeatInterval,
        @DefaultValue("1s") Duration reaperInterval,
        @DefaultValue Sweeper sweeper,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue Bounded bounded,
        @DefaultValue Split split,
        @DefaultValue Buffered buffered) {

    public record Render(@DefaultValue("100") int pageMillis) {}

    public record Workers(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("3") int perQueue,
            @DefaultValue("50ms") Duration pollInterval) {}

    public record Sweeper(@DefaultValue("2s") Duration interval, @DefaultValue("10s") Duration age) {}

    public record Bounded(@DefaultValue("1000") long maxPending, @DefaultValue("30s") Duration retryAfter) {}

    public record Split(
            @DefaultValue("20") int fastMaxPages,
            @DefaultValue("2") int fastWorkers,
            @DefaultValue("1") int slowWorkers,
            @DefaultValue("5s") Duration fastMaxRun) {}

    public record Buffered(
            @DefaultValue("long-running-tasks.export-jobs") String topic,
            @DefaultValue("4") int partitions,
            @DefaultValue("200") long window) {}
}
