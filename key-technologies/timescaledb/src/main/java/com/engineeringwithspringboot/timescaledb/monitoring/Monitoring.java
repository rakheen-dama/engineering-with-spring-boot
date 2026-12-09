package com.engineeringwithspringboot.timescaledb.monitoring;

import com.engineeringwithspringboot.timescaledb.db.Query;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

/** Episode 9: where the agents' samples go, how the dashboard charts them, and what the jobs do as time passes. */
public interface Monitoring {

    /** The hypertable the agents write to. */
    String raw();

    /** Every tier: the raw hypertable, then its continuous aggregates. */
    List<String> tables();

    /** Empties every tier, so a replay starts from nothing. */
    void clear();

    /** One point per host per {@link #resolution}. Rows: bucket, host, usage. */
    Query chart(OffsetDateTime from, OffsetDateTime to);

    /**
     * What the background jobs have done by {@code now}: the same procedures {@link #policies()} schedules, called
     * with an explicit time, so a test can replay a month of them.
     */
    void maintain(OffsetDateTime now);

    /** The policies {@code Policies} registers with the job scheduler when {@code ewsb.policies.enabled}. */
    List<String> policies();

    /** Per minute up to a day, per hour beyond: a chart has a few hundred points per host, whatever its range. */
    static Duration resolution(OffsetDateTime from, OffsetDateTime to) {
        return Duration.between(from, to).compareTo(Duration.ofDays(1)) <= 0 ? Duration.ofMinutes(1) : Duration.ofHours(1);
    }
}
