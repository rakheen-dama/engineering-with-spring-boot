package com.engineeringwithspringboot.timescaledb.support;

import com.engineeringwithspringboot.timescaledb.fleet.Fleet;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * What the fleet really reported, recomputed from the generator functions (V1__fleet.sql) without reading any
 * table: the answer every strategy must give.
 */
public final class Truth {

    /** Average usage per host, or per host and {@code bucket}: see {@link #key}. */
    public static Map<String, Double> averages(JdbcClient jdbc, OffsetDateTime from, OffsetDateTime to, Duration every,
                                               int hosts, Fleet.Agent agent, Duration bucket) {
        var answer = new LinkedHashMap<String, Double>();
        jdbc.sql("""
                        SELECT 'host-' || lpad(h::text, 2, '0') AS host, time_bucket(:bucket::interval, t) AS bucket,
                               avg(fleet_usage(t, h)) AS usage
                        FROM generate_series(:from, :to - :every::interval, :every::interval) AS t,
                             generate_series(1, :hosts) AS h
                        WHERE :steady OR fleet_reports(t, h)
                        GROUP BY 1, 2 ORDER BY 1, 2
                        """)
                .param("from", from).param("to", to).param("every", every.toSeconds() + " seconds").param("hosts", hosts)
                .param("steady", agent == Fleet.Agent.STEADY)
                .param("bucket", bucket == null ? null : bucket.toSeconds() + " seconds")
                .query(rs -> {
                    answer.put(key(rs.getString("host"), rs.getObject("bucket", OffsetDateTime.class)), rs.getDouble("usage"));
                });
        return answer;
    }

    /** "host-03 @ 2026-01-08T05:00:00Z", or just the host when there is no bucket. */
    public static String key(String host, OffsetDateTime bucket) {
        return bucket == null ? host : host + " @ " + bucket.toInstant();
    }

    private Truth() {
    }
}
