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

    private static final java.util.concurrent.atomic.AtomicInteger DAYS_AHEAD = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * A millisecond a day further ahead than the last test's. Time ids never go backwards ({@code TimeUuids} keeps
     * counting from the latest it issued), so each test freezes the clock later than any time used before it.
     */
    static Instant ahead() {
        return Instant.now().plus(java.time.Duration.ofDays(DAYS_AHEAD.incrementAndGet()))
                .truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
    }

    @Test
    void fiftyMessagesInOneMillisecondAreFiftyRows() throws Exception {
        long channel = Ids.fresh();
        var instant = ahead();
        clock.freeze(instant);

        var posted = new java.util.concurrent.CopyOnWriteArrayList<Message>();
        Race.run(POSTS, author -> posted.add(messages().post(channel, author, "message from " + author)));
        assertThat(posted).as("precondition: every post's key carries the same millisecond")
                .extracting(Message::sentAt).containsOnly(instant);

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
        var start = ahead();
        for (int i = 0; i < 5; i++) {
            clock.freeze(start.plusSeconds(i));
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
