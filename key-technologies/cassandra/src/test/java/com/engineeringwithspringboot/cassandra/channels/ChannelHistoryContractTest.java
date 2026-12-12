package com.engineeringwithspringboot.cassandra.channels;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.TestClock;
import com.engineeringwithspringboot.cassandra.support.CassandraCluster;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Nodes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 9: a busy channel two months old. Scrolling back returns every message newest first, a page costs at
 * most two partition reads, and no partition outgrows the budget: 1 MiB here, a scaled-down stand-in for the
 * size Cassandra's docs and Discord's write-up warn about (Discord kept a partition under about 100 MB).
 */
@CassandraIntegrationTest
public abstract class ChannelHistoryContractTest {

    static final long PARTITION_BUDGET_BYTES = 1024 * 1024;
    static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");

    @Autowired Map<String, ChannelHistory> strategies;
    @Autowired Cql cql;
    @Autowired TestClock clock;
    @Autowired CassandraCluster cluster;

    protected abstract String strategy();

    ChannelHistory history() {
        return strategies.get(strategy());
    }

    @AfterEach
    void releaseClock() {
        clock.release();
    }

    /** A channel created {@code days} ago with {@code perDay} messages a day, oldest first, stored. */
    List<ChannelMessage> channel(int days, int perDay) {
        var messages = SyntheticHistory.channel(NOW, days, perDay);
        clock.freeze(NOW);
        history().store(messages);
        return messages;
    }

    @Test
    void scrollingBackReturnsEveryMessageNewestFirstAtMostTwoPartitionsAPage() {
        var messages = channel(35, 40);
        long channel = messages.getFirst().channelId();

        var seen = new ArrayList<ChannelMessage>();
        Long before = null;
        int mostReads = 0;
        while (true) {
            Long cursor = before;
            var traced = cql.traced(() -> history().page(channel, cursor, 100));
            if (traced.result().isEmpty()) break;
            mostReads = Math.max(mostReads, traced.executions().size());
            seen.addAll(traced.result());
            before = traced.result().getLast().messageId();
        }

        assertThat(seen).isEqualTo(messages.reversed());
        assertThat(mostReads).as("partition reads for one page of 100").isLessThanOrEqualTo(2);
    }

    @Test
    void noPartitionOutgrowsTheBudget() {
        channel(60, 250);
        // Flush, then compact: tablestats sizes partitions per SSTable, so a partition split over several SSTables
        // would show as fragments. One major compaction leaves one SSTable per node with every partition whole.
        Nodes.names().forEach(node -> cluster.nodetool(node, "flush", "chat", history().table()));
        Nodes.names().forEach(node -> cluster.nodetool(node, "compact", "chat", history().table()));

        long largest = Nodes.names().stream().mapToLong(this::largestPartitionBytes).max().orElseThrow();
        System.out.printf("%s: largest partition of chat.%s is %,d bytes%n", strategy(), history().table(), largest);

        assertThat(largest)
                .as("the largest partition of chat.%s, as nodetool tablestats reports it after a major compaction"
                        + " (Compacted partition maximum bytes), for a 60-day channel with 250 messages a day", history().table())
                .isLessThanOrEqualTo(PARTITION_BUDGET_BYTES);
    }

    private static final Pattern MAX_BYTES = Pattern.compile("Compacted partition maximum bytes: (\\d+)");

    long largestPartitionBytes(String node) {
        var stats = cluster.nodetool(node, "tablestats", "chat." + history().table());
        var m = MAX_BYTES.matcher(stats);
        assertThat(m.find()).as(stats).isTrue();
        return Long.parseLong(m.group(1));
    }
}
