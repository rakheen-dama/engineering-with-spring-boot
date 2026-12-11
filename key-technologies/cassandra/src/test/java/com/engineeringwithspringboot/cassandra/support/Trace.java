package com.engineeringwithspringboot.cassandra.support;

import static com.datastax.oss.driver.api.core.DefaultConsistencyLevel.QUORUM;
import static org.awaitility.Awaitility.await;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.cql.ExecutionInfo;
import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What Cassandra's query trace says some statements did, read from {@code system_traces.events}. Every node that
 * worked on a request (the coordinator and each replica it asked) writes its own events, in the background, so
 * each session is read until it is finished and its events stop changing. Traces are read at QUORUM (the schema
 * gives {@code system_traces} three copies), so one node may be paused.
 */
public record Trace(List<Event> events) {

    /** One line of the trace, and the node (its address on the Docker network) that wrote it. */
    public record Event(String activity, InetAddress source) {
    }

    private static final Pattern LIVE_ROWS = Pattern.compile("Read (\\d+) live rows and (\\d+) tombstone cells");
    private static final Pattern SSTABLES = Pattern.compile("Merged data from memtables and (\\d+) sstables");

    public static Trace of(CqlSession session, List<ExecutionInfo> executions) {
        var events = new ArrayList<Event>();
        for (var execution : executions) {
            UUID id = execution.getTracingId();
            if (id != null) events.addAll(settled(session, id));
        }
        return new Trace(List.copyOf(events));
    }

    private static List<Event> settled(CqlSession session, UUID id) {
        var last = new AtomicReference<List<Event>>();
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(200)).until(() -> {
            var done = session.execute(SimpleStatement.newInstance(
                    "SELECT duration FROM system_traces.sessions WHERE session_id = ?", id).setConsistencyLevel(QUORUM)).one();
            var now = session.execute(SimpleStatement.newInstance(
                            "SELECT activity, source FROM system_traces.events WHERE session_id = ?", id)
                    .setConsistencyLevel(QUORUM)).all().stream()
                    .map(r -> new Event(r.getString("activity"), r.getInetAddress("source"))).toList();
            boolean settled = done != null && !done.isNull("duration") && now.equals(last.get());
            last.set(now);
            return settled;
        });
        return last.get();
    }

    /** Events whose activity starts with {@code prefix}. */
    public long count(String prefix) {
        return events.stream().filter(e -> e.activity().startsWith(prefix)).count();
    }

    public boolean mentions(String fragment) {
        return events.stream().anyMatch(e -> e.activity().contains(fragment));
    }

    /** "Executing single-partition query on ...": one per replica that read one partition. */
    public long singlePartitionReads() {
        return count("Executing single-partition query");
    }

    /** "Executing seq scan across ...": a replica scanning a token range, partition after partition. */
    public long rangeScans() {
        return count("Executing seq scan");
    }

    /** The sum of "Read N live rows and M tombstone cells" over every replica. */
    public long liveRowsRead() {
        return sum(LIVE_ROWS, 1);
    }

    public long tombstoneCellsRead() {
        return sum(LIVE_ROWS, 2);
    }

    /**
     * The most live rows any one replica read: the sum of its "Read N live rows" lines. Unlike the total, this
     * doesn't depend on how many replicas were asked: Cassandra's speculative retry ("speculating read retry",
     * table option {@code speculative_retry = '99p'}) asks one more replica when one is slower than usual.
     */
    public long mostLiveRowsByOneReplica() {
        return mostByOneReplica(1);
    }

    public long mostTombstonesByOneReplica() {
        return mostByOneReplica(2);
    }

    private long mostByOneReplica(int group) {
        return events.stream().map(e -> java.util.Map.entry(e.source(), LIVE_ROWS.matcher(e.activity())))
                .filter(e -> e.getValue().find())
                .collect(Collectors.groupingBy(java.util.Map.Entry::getKey,
                        Collectors.summingLong(e -> Long.parseLong(e.getValue().group(group)))))
                .values().stream().mapToLong(Long::longValue).max().orElse(0);
    }

    /** The most SSTables (plus memtables) any one read merged: "Merged data from memtables and N sstables". */
    public long mostSstablesMerged() {
        return events.stream().map(e -> SSTABLES.matcher(e.activity())).filter(java.util.regex.Matcher::find)
                .mapToLong(m -> Long.parseLong(m.group(1))).max().orElse(0);
    }

    /** The nodes that wrote at least one event: the coordinator and every replica it asked. */
    public Set<InetAddress> nodes() {
        return events.stream().map(Event::source).collect(Collectors.toSet());
    }

    private long sum(Pattern pattern, int group) {
        return events.stream().map(e -> pattern.matcher(e.activity())).filter(java.util.regex.Matcher::find)
                .mapToLong(m -> Long.parseLong(m.group(group))).sum();
    }

    @Override
    public String toString() {
        return events.stream().map(e -> e.source().getHostAddress() + "  " + e.activity())
                .collect(Collectors.joining("\n  ", "trace:\n  ", ""));
    }
}
