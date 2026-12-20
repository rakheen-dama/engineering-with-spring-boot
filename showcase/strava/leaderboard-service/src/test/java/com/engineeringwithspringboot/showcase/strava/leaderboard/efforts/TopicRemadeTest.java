package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.strava.leaderboard.support.BoardTest;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Postgres;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.Redis;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The topic is deleted, made again and filled past the old positions. An old position says nothing about the new topic. */
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class TopicRemadeTest extends BoardTest {

    private static final Redis REDIS = Redis.notStarted();
    private static String database;

    @DynamicPropertySource
    static void own(DynamicPropertyRegistry registry) {
        REDIS.start();
        database = own(registry, REDIS::port);
    }

    @AfterAll
    static void stop() {
        REDIS.stop();
    }

    @Autowired
    private KafkaListenerEndpointRegistry listeners;
    @Autowired
    private ReadTopics topics;

    @Override
    protected Redis redis() {
        return REDIS;
    }

    @Override
    protected String database() {
        return database;
    }

    @BeforeEach
    void somethingWasRead() {
        awaitBuilt();
        await("two consumers with two partitions each").atMost(Duration.ofSeconds(30)).until(() -> listeners.getListenerContainers()
                .iterator().next().getAssignmentsByClientId().values().stream().map(Collection::size).toList().equals(List.of(2, 2)));
        fill(60);
        awaitApplied();
        assertThat(kafka().ends(topic).values()).as("every partition has an old position").allMatch(end -> end > 0);
    }

    /** Both consumers stand still for a moment, shorter than their session's timeout: the rebuild's lock is taken. */
    @Test
    void whileTheListenerStandsStill(CapturedOutput output) throws SQLException {
        long before = efforts();
        long held;
        try (var latch = Postgres.connect(database); var statement = latch.createStatement()) {
            statement.execute("SELECT pg_advisory_lock(hashtext('leaderboard-rebuild'))");
            held = fill(40);
            await("both consumers stand still").atMost(Duration.ofSeconds(8)).pollInterval(Duration.ofMillis(20)).until(() -> waiting() == 2);
            kafka().remake(topic);
            before += fill(200);
        }
        long atLeast = before;
        await("every activity of the new topic counts").atMost(Duration.ofSeconds(40)).until(() -> efforts() >= atLeast);
        assertThat(efforts()).isLessThanOrEqualTo(before + held);              // what was read of the old one counts too
        awaitApplied();
        boardsAreTrue("world", "GB");
        assertThat(output.getAll()).as("a topic made anew is no reason for a line per fetch, nor a client's settings")
                .doesNotContain("unknown topic or partition", "ConsumerConfig values", "AdminClientConfig values");
    }

    /** It wrote down an old position late, after the topic was made again, and ended. The next start has to know. */
    @Test
    void whileTheServiceIsDown() throws Exception {
        long before = efforts();
        listeners.stop();
        kafka().remake(topic);
        before += fill(200);
        var late = new HashMap<TopicPartition, OffsetAndMetadata>();
        kafka().ends(topic).keySet().forEach(partition -> late.put(partition, new OffsetAndMetadata(20)));
        try (var admin = kafka().admin()) {
            admin.alterConsumerGroupOffsets(group, late).all().get();
        }
        listeners.start();
        long expected = before;
        await("every activity of the new topic counts").atMost(Duration.ofSeconds(40)).until(() -> efforts() == expected);
        awaitApplied();
        boardsAreTrue("world", "GB");
    }

    /** What was read is taken out behind the listener's back: if it read it again, also after a start, it would be there again. */
    @Test
    void theSameTopicIsNotReadAgain() throws SQLException {
        assertThat(number("SELECT count(*) FROM read_topics")).as("partitions remembered").isEqualTo(4);
        Postgres.admin(database, "DELETE FROM efforts");
        topics.look();
        listeners.stop();
        listeners.start();
        topics.look();
        fill(60);                                                                // behind whatever it went back to
        awaitApplied();
        assertThat(efforts()).isEqualTo(60);
        REDIS.commands().flushall();                                             // its boards still have what was taken out
        awaitBuilt();
    }

    private int fill(int activities) {
        for (int i = 0; i < activities; i++) {
            send(activity(somebody("f"), "GB", "RUN", i % 5, 100 + i));
        }
        return activities;
    }

    private long efforts() throws SQLException {
        return number("SELECT count(*) FROM efforts");
    }

    private long waiting() throws SQLException {
        return number("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted");
    }

    private static long number(String sql) throws SQLException {
        try (var db = Postgres.connect(database); var statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }
}
