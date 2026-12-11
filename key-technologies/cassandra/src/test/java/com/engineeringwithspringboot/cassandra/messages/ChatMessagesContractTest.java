package com.engineeringwithspringboot.cassandra.messages;

import static org.assertj.core.api.Assertions.assertThat;

import com.datastax.oss.driver.api.core.cql.SimpleStatement;
import com.datastax.oss.driver.api.core.DefaultConsistencyLevel;
import com.engineeringwithspringboot.cassandra.CassandraIntegrationTest;
import com.engineeringwithspringboot.cassandra.TestClock;
import com.engineeringwithspringboot.cassandra.support.Cql;
import com.engineeringwithspringboot.cassandra.support.Ids;
import com.engineeringwithspringboot.cassandra.support.Race;
import com.engineeringwithspringboot.cassandra.support.Trace;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 1: every message posted is a row stored, and the latest page comes from one partition, newest first. */
@CassandraIntegrationTest
public abstract class ChatMessagesContractTest {

    static final int POSTS = 50;

    @Autowired Map<String, ChatMessages> strategies;
    @Autowired Cql cql;
    @Autowired TestClock clock;

    protected abstract String strategy();

    ChatMessages messages() {
        return strategies.get(strategy());
    }

    @AfterEach
    void releaseClock() {
        clock.release();
    }

    @Test
    void fiftyMessagesInOneMillisecondAreFiftyRows() throws Exception {
        long channel = Ids.fresh();
        clock.freeze(Instant.parse("2026-12-11T09:00:00.123Z"));

        Race.run(POSTS, author -> messages().post(channel, author, "message from " + author));

        var rows = cql.execute(SimpleStatement.newInstance(
                        "SELECT content, WRITETIME(content) AS written FROM " + messages().table() + " WHERE channel_id = ?",
                        channel)
                .setConsistencyLevel(DefaultConsistencyLevel.ALL)).all();
        assertThat(rows.size())
                .as("rows stored after %d posts in the same millisecond. An INSERT with an existing primary key"
                        + " overwrites that row, and the latest WRITETIME wins: Cassandra kept %s",
                        POSTS, rows.stream().map(r -> "'%s' (written at %d µs)".formatted(r.getString("content"),
                                r.getLong("written"))).limit(3).toList())
                .isEqualTo(POSTS);
    }

    @Test
    void theLatestPageComesFromOnePartitionNewestFirst() {
        long channel = Ids.fresh();
        for (int i = 0; i < 5; i++) {
            clock.freeze(Instant.parse("2026-12-11T09:00:00Z").plusSeconds(i));
            messages().post(channel, 7, "message " + i);
        }

        var traced = cql.traced(() -> messages().latest(channel, 3));
        var trace = Trace.of(cql.session(), traced.executions());

        assertThat(traced.result()).extracting(Message::content).containsExactly("message 4", "message 3", "message 2");
        assertThat(trace.rangeScans()).as("range scans. %s", trace).isZero();
        assertThat(trace.mostLiveRowsByOneReplica()).as("rows read by any one replica for a page of 3. %s", trace)
                .isEqualTo(3);
    }
}
