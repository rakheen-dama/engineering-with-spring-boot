package com.engineeringwithspringboot.showcase.topk.toptitles.snapshots;

import com.engineeringwithspringboot.showcase.topk.toptitles.TitlesProperties;
import com.engineeringwithspringboot.showcase.topk.toptitles.redis.Redis;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.OutageLog;
import java.time.Duration;
import java.util.Collection;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.stereotype.Component;

/**
 * Copies the topic to Redis: all of it at the start and whenever Redis may miss something, then what comes. Whatever fails, it
 * begins again a second later, for ever. Several instances may do this at once: the scripts let no older snapshot over a newer one.
 */
@Component
class Copying implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(Copying.class);
    private static final Duration A_SECOND = Duration.ofSeconds(1);
    private static final int QUIET_SECONDS = 5;                       // loan-counter publishes every 2 s

    private final Snapshots snapshots;
    private final ConsumerFactory<String, String> consumers;
    private final ChangeReader reader;
    private final String topicName;
    private final OutageLog kafka = new OutageLog(log, "Kafka");
    private final CountDownLatch stopping = new CountDownLatch(1);
    private volatile Topic reading;
    private volatile Thread thread;
    private boolean saidNothingThere;

    Copying(Snapshots snapshots, ConsumerFactory<String, String> consumers, ChangeReader reader, TitlesProperties properties) {
        this.snapshots = snapshots;
        this.consumers = consumers;
        this.reader = reader;
        this.topicName = properties.snapshotsTopic();
    }

    private void run() {
        while (!isStopping()) {
            try {
                snapshots.full();                                      // without Redis there is no use in reading the topic
                copy();
            } catch (Redis.Away e) {
                // said by Redis, once
            } catch (KafkaException e) {
                if (!isStopping()) {
                    kafka.failed(e);
                }
            } catch (Throwable e) {                                    // whatever it is, this thread goes on
                log.error("copying the snapshots failed; again in a second", e);
            }
            pause();
        }
    }

    private void copy() {
        try (var topic = new Topic(consumers.createConsumer(), reader, topicName)) {
            reading = topic;
            while (!isStopping() && fill(topic)) {
                goOn(topic);
            }
        } finally {
            reading = null;
        }
    }

    /** Nothing is written before the topic has been read to its end, so nobody ever sees an old snapshot go by. */
    private boolean fill(Topic topic) {
        var all = topic.all();
        kafka.answered();
        if (all.stream().noneMatch(Change::isBoard)) {
            if (!saidNothingThere) {
                log.info("The topic holds no figures yet; looking every second");
                saidNothingThere = true;
            }
            return false;
        }
        var fill = UUID.randomUUID().toString();
        snapshots.begin(fill);
        write(all);
        if (!snapshots.finish(fill)) {
            log.warn("Redis lost its memory while the snapshots were copied; again in a second");
            return false;
        }
        log.info("Redis has all {} snapshots of the topic, up to revision {}", all.size(),
                all.stream().mapToLong(Change::revision).max().orElseThrow());
        saidNothingThere = false;
        return true;
    }

    /** Until Redis has lost its memory. The marker is looked for every second and before anything is written. */
    private void goOn(Topic topic) {
        int quiet = 0;
        while (!isStopping()) {
            var changes = topic.next(A_SECOND);
            if (!snapshots.full()) {
                log.warn("Redis has lost its memory; copying the topic again");
                return;
            }
            write(changes);
            quiet = changes.isEmpty() ? quiet + 1 : 0;
            if (quiet == QUIET_SECONDS) {
                topic.askKafka();
                quiet = 0;
            }
        }
    }

    private void write(Collection<Change> changes) {
        for (var change : changes) {
            if (change.json() == null) {
                snapshots.drop(change.key(), change.revision());
            } else {
                snapshots.keep(change.key(), change.revision(), change.json());
            }
        }
    }

    private boolean isStopping() {
        return stopping.getCount() == 0;
    }

    private void pause() {
        try {
            stopping.await(A_SECOND.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void start() {
        thread = Thread.ofPlatform().name("copying").daemon().start(this::run);
    }

    @Override
    public void stop() {
        stopping.countDown();
        var topic = reading;
        if (topic != null) {
            topic.wakeUp();
        }
        try {
            thread.join(Duration.ofSeconds(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return thread != null && thread.isAlive();
    }
}
