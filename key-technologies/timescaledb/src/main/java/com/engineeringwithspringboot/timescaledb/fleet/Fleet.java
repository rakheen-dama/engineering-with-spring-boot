package com.engineeringwithspringboot.timescaledb.fleet;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Loads the synthetic fleet into a table, and writes samples the way an ingest endpoint would. The values come
 * from the SQL function {@code fleet_usage} (V1__fleet.sql), so a test can recompute what any query should return.
 */
@Component
public class Fleet {

    /** Tests load fixed days from here on, so chunk boundaries (midnight UTC) and answers never move. */
    public static final OffsetDateTime START = OffsetDateTime.of(2026, 1, 8, 0, 0, 0, 0, ZoneOffset.UTC);

    /** How a host's agent reports. */
    public enum Agent {
        /** One sample every interval, whatever the load. */
        STEADY,
        /** Backs off under load ({@code fleet_reports}): busy minutes hold fewer samples. */
        SHEDDING
    }

    private final JdbcClient jdbc;

    Fleet(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static String host(int n) {
        return "host-%02d".formatted(n);
    }

    /** Empties the table and loads {@code hosts} hosts reporting every {@code every} in [from, to). */
    public long load(String table, OffsetDateTime from, OffsetDateTime to, Duration every, int hosts, Agent agent) {
        jdbc.sql("TRUNCATE " + table).update();
        return append(table, from, to, every, hosts, agent);
    }

    /** Adds what the hosts reported in [from, to), keeping what is there. */
    public long append(String table, OffsetDateTime from, OffsetDateTime to, Duration every, int hosts, Agent agent) {
        return jdbc.sql("""
                        INSERT INTO %s (time, host, usage)
                        SELECT t, 'host-' || lpad(h::text, 2, '0'), fleet_usage(t, h)
                        FROM generate_series(:from, :to - :every::interval, :every::interval) AS t,
                             generate_series(1, :hosts) AS h
                        WHERE :steady OR fleet_reports(t, h)
                        ORDER BY t, h
                        """.formatted(table))
                .param("from", from).param("to", to).param("every", every.toSeconds() + " seconds")
                .param("hosts", hosts).param("steady", agent == Agent.STEADY)
                .update();
    }

    /**
     * Episodes 3 and 4: the {@code requests} measurement. Every request has its own id (a high-cardinality value);
     * its latency follows the host's load.
     */
    public long loadRequests(String table, OffsetDateTime from, OffsetDateTime to, Duration every, int hosts) {
        jdbc.sql("TRUNCATE " + table).update();
        return jdbc.sql("""
                        INSERT INTO %s (time, host, request_id, latency_ms)
                        SELECT t, 'host-' || lpad(h::text, 2, '0'), fleet_request_id(t, h), 3 * fleet_usage(t, h)
                        FROM generate_series(:from, :to - :every::interval, :every::interval) AS t,
                             generate_series(1, :hosts) AS h
                        ORDER BY t, h
                        """.formatted(table))
                .param("from", from).param("to", to).param("every", every.toSeconds() + " seconds")
                .param("hosts", hosts)
                .update();
    }

    /** The id of the request host {@code n} served at {@code time}, as {@link #loadRequests} made it. */
    public String requestId(OffsetDateTime time, int host) {
        return jdbc.sql("SELECT fleet_request_id(?, ?)").param(time).param(host).query(String.class).single();
    }

    /** One statement for the whole batch: the arrays travel as three parameters and unnest into rows. */
    public int insert(String table, List<Sample> samples) {
        return jdbc.sql("""
                        INSERT INTO %s (time, host, usage)
                        SELECT * FROM unnest(:times::text[]::timestamptz[], :hosts::text[], :usages::float8[])
                        """.formatted(table))
                .param("times", samples.stream().map(s -> s.time().toString()).toArray(String[]::new))
                .param("hosts", samples.stream().map(Sample::host).toArray(String[]::new))
                .param("usages", samples.stream().map(Sample::usage).toArray(Double[]::new))
                .update();
    }
}
