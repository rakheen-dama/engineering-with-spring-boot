package com.engineeringwithspringboot.multistep;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("multistep")
public record MultiStepProperties(
        Duration lease,
        Duration recoveryInterval,
        Duration pickDeadline,
        Duration outboxInterval,
        Temporal temporal,
        Dbos dbos,
        Cdc cdc) {

    public record Temporal(String target, String taskQueue, boolean workerEnabled) {
    }

    /** Episode 10. The executor id is how DBOS knows which pending workflows are "mine" after a restart. */
    public record Dbos(String executorId) {
    }

    /** Episode 11. Only one instance may run the relay: there is one replication slot. */
    public record Cdc(boolean enabled, Duration heartbeat) {
    }
}
