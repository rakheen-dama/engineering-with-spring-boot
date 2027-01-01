package com.engineeringwithspringboot.showcase.topk.loancounter.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Flush;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.FlushWriter;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.PositionMoved;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Starts;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.App;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Counter;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Desks;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Kafka;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.OutageLog;
import com.engineeringwithspringboot.showcase.topk.loancounter.support.Postgres;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.InstantSource;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.ConsumerInterceptor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.transaction.TransactionSystemException;
import tools.jackson.databind.json.JsonMapper;

/** The reading thread breaks off at the worst moments, by an Error or by an answer that got lost: every loan still counts once. */
class BrokenOffTest {

    private Counter counter;
    private Desks desks;
    private App app;
    private Reader reader;

    @BeforeEach
    void start() {
        counter = new Counter(Kafka.shared());
        desks = new Desks(counter.kafka, counter.topic);
        app = counter.app("spring.kafka.consumer.properties.interceptor.classes=" + BreaksOff.class.getName());
        counter.awaitCounted();
        app.context.getBean(Reader.class).stop();
    }

    @AfterEach
    void stop() {
        BreaksOff.armed = false;
        if (reader != null) {
            reader.stop();
        }
        app.close();
        desks.close();
    }

    private <T> T bean(Class<T> type) {
        return app.context.getBean(type);
    }

    /** 20 loans of each of eight titles, which are on all four shards, wait in Kafka; then a reader with these parts begins. */
    private void read(LoanRecords records, FlushWriter writer) {
        for (int i = 0; i < 20; i++) {
            desks.handIn("a", "b", "c", "d", "e", "f", "g", "h");
        }
        reader = new Reader(new Session.Tools(bean(CounterProperties.class), bean(Shards.class), bean(LoansTopic.class), bean(Topics.class),
                records, bean(NetworkTime.class), bean(InstantSource.class), writer, bean(Starts.class)), bean(ConsumerFactory.class), bean(OutageLog.class));
        reader.start();
    }

    private FlushWriter writer() {
        return bean(FlushWriter.class);
    }

    @Test
    void whileRecordsAreAdded() {
        var read = new AtomicInteger();
        read(new LoanRecords(new JsonMapper()) {
            @Override
            Read read(ConsumerRecord<String, String> record) {
                if (read.incrementAndGet() == 41) {
                    throw new NoClassDefFoundError("in the middle of a poll's records");
                }
                return super.read(record);
            }
        }, writer());
        counter.assertExact(desks);
        assertThat(read.get()).as("records that were read").isGreaterThan(160);
    }

    /** Shards 0 and 1 have been written, 2 and 3 haven't. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void betweenTwoShards(int times) {
        var left = new AtomicInteger(times);
        read(bean(LoanRecords.class), new FlushWriter(bean(NetworkTime.class), bean(InstantSource.class)) {
            @Override
            public void write(Shard shard, Flush flush) {
                if (shard.index() == 2 && !flush.copies().isEmpty() && left.getAndDecrement() > 0) {
                    throw new NoClassDefFoundError("between two shards");
                }
                super.write(shard, flush);
            }
        });
        counter.assertExact(desks);
        assertThat(left.get()).isLessThanOrEqualTo(0);
    }

    /** The client has moved its position past records that nobody was given. */
    @Test
    void afterThePollHasMovedOn() {
        BreaksOff.armed = true;
        read(bean(LoanRecords.class), writer());
        counter.assertExact(desks);
        assertThat(BreaksOff.armed).as("it hasn't broken off").isFalse();
    }

    /** Kafka calls it with the records at the end of a poll, and lets an Error through. */
    public static final class BreaksOff implements ConsumerInterceptor<String, String> {

        static volatile boolean armed;

        @Override
        public ConsumerRecords<String, String> onConsume(ConsumerRecords<String, String> records) {
            if (armed) {
                armed = false;
                throw new NoClassDefFoundError("at the end of a poll");
            }
            return records;
        }

        @Override
        public void onCommit(Map<TopicPartition, OffsetAndMetadata> offsets) {
        }

        @Override
        public void close() {
        }

        @Override
        public void configure(Map<String, ?> configs) {
        }
    }

    // ---------------------------------------------------------------- the answer to a commit gets lost

    private static TransactionSystemException lost() {
        return new TransactionSystemException("the answer to the commit got lost");
    }

    /** It was committed, and the writer is told that it wasn't: once on every shard. */
    @Test
    void committedAndNotAnswered() {
        var answers = new AtomicInteger();
        read(bean(LoanRecords.class), new FlushWriter(bean(NetworkTime.class), bean(InstantSource.class)) {
            private int next;

            @Override
            public void write(Shard shard, Flush flush) {
                super.write(shard, flush);
                if (shard.index() == next && !flush.copies().isEmpty()) {
                    next++;
                    answers.incrementAndGet();
                    throw lost();
                }
            }
        });
        counter.assertExact(desks);
        assertThat(answers.get()).isEqualTo(4);
    }

    /**
     * It is still under way when the writer gives it up: the reader looks up the old position, reads the same loans again, and
     * stands with them behind the lock of the first transaction when that is committed.
     */
    @Test
    void committedLater() throws Exception {
        try (var threads = Executors.newVirtualThreadPerTaskExecutor();
             var holder = DriverManager.getConnection(counter.urls.get(0), "counter", Postgres.PASSWORD)) {
            holder.setAutoCommit(false);
            var again = new AtomicInteger();
            var moved = new AtomicInteger();
            var late = new AtomicReference<Future<?>>();
            read(bean(LoanRecords.class), new FlushWriter(bean(NetworkTime.class), bean(InstantSource.class)) {
                @Override
                public void write(Shard shard, Flush flush) {
                    if (shard.index() != 0 || late.get() == null && flush.copies().isEmpty()) {
                        super.write(shard, flush);
                    } else if (late.get() == null) {
                        holdPositions(holder);
                        late.set(threads.submit(() -> super.write(shard, flush)));
                        await().atMost(Duration.ofSeconds(9)).until(() -> waiting("UPDATE positions") == 1);
                        throw lost();
                    } else {
                        again.incrementAndGet();
                        try {
                            super.write(shard, flush);
                        } catch (PositionMoved e) {
                            moved.incrementAndGet();
                            throw e;
                        }
                    }
                }
            });
            await("the second one to wait for the first").atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofMillis(20))
                    .until(() -> again.get() > 0 && waiting("SELECT minute FROM window_position") > 0);
            holder.rollback();
            late.get().get();                                                 // committed, after all
            counter.assertExact(desks);
            assertThat(moved.get()).as("refused, since the first one has moved the position").isEqualTo(1);
        }
    }

    /** It hasn't even begun when the writer gives it up, and comes when the same loans are counted. */
    @Test
    void begunLater() {
        var late = new AtomicReference<Flush>();
        read(bean(LoanRecords.class), new FlushWriter(bean(NetworkTime.class), bean(InstantSource.class)) {
            @Override
            public void write(Shard shard, Flush flush) {
                if (shard.index() == 0 && late.get() == null && !flush.copies().isEmpty()) {
                    late.set(flush);
                    throw lost();
                }
                super.write(shard, flush);
            }
        });
        counter.assertExact(desks);
        assertThatThrownBy(() -> writer().write(bean(Shards.class).of(0), late.get())).isInstanceOf(PositionMoved.class);
        counter.assertExact(desks);
    }

    private static void holdPositions(java.sql.Connection holder) {
        try (var statement = holder.createStatement()) {
            statement.execute("SELECT * FROM positions FOR UPDATE");
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** How many statements that begin like this wait for a lock on shard 0. */
    private long waiting(String statement) {
        return counter.shard(0).sql("""
                SELECT count(*) FROM pg_stat_activity
                WHERE datname = current_database() AND wait_event_type = 'Lock' AND starts_with(ltrim(query), ?)""").param(statement)
                .query(Long.class).single();
    }
}
