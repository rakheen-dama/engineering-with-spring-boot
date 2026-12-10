package com.engineeringwithspringboot.datamodeling.widecolumn;

import static org.awaitility.Awaitility.await;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.cql.ExecutionInfo;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * What Cassandra's trace says some statements did, read from {@code system_traces}. Cassandra writes trace events
 * in the background, so each session is read until it is finished and its events stop changing.
 *
 * @param singlePartitionQueries "Executing single-partition query on ..." events
 * @param scans                  "Executing seq scan across ..." events (a range scan over partitions)
 * @param rowsRead               the sum of "Read N live rows ..." events
 */
public record Trace(int singlePartitionQueries, int scans, long rowsRead, List<String> activities) {

    private static final Pattern ROWS = Pattern.compile("Read (\\d+) live rows");

    public static Trace of(CqlSession session, List<ExecutionInfo> executions) {
        var activities = new ArrayList<String>();
        for (var execution : executions) {
            UUID id = execution.getTracingId();
            if (id != null) activities.addAll(settled(session, id));
        }
        int single = 0, scans = 0;
        long rows = 0;
        for (var activity : activities) {
            if (activity.startsWith("Executing single-partition query")) single++;
            if (activity.startsWith("Executing seq scan")) scans++;
            var read = ROWS.matcher(activity);
            if (read.find()) rows += Long.parseLong(read.group(1));
        }
        return new Trace(single, scans, rows, List.copyOf(activities));
    }

    private static List<String> settled(CqlSession session, UUID id) {
        var last = new AtomicReference<List<String>>();
        await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(100)).until(() -> {
            var done = session.execute("SELECT duration FROM system_traces.sessions WHERE session_id = ?", id).one();
            var now = session.execute("SELECT activity FROM system_traces.events WHERE session_id = ?", id).all()
                    .stream().map(r -> r.getString("activity")).toList();
            boolean settled = done != null && !done.isNull("duration") && now.equals(last.get());
            last.set(now);
            return settled;
        });
        return last.get();
    }

    @Override
    public String toString() {
        return "%d single-partition queries, %d scans, %d rows read".formatted(singlePartitionQueries, scans, rowsRead);
    }
}
