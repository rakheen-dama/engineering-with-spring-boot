package com.engineeringwithspringboot.showcase.uber.ride.events;

import com.engineeringwithspringboot.showcase.uber.ride.RideProperties;
import com.engineeringwithspringboot.showcase.uber.ride.support.OutageLog;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.stereotype.Component;

/**
 * Whether there is any point in sending now: every partition of the three topics has a leader that answers ListOffsets. A batch
 * onto a topic that has just been made can leave the idempotent producer stuck. Asked at the start and after every failure, and
 * before a transaction begins, so that none stays open while Kafka is away.
 */
@Component
class Broker {

    private static final long PAUSE = Duration.ofSeconds(1).toNanos();

    private final KafkaAdmin settings;
    private final ProducerFactory<String, String> producers;
    private final List<String> topics;
    private final OutageLog log = new OutageLog(LoggerFactory.getLogger(Broker.class), "Kafka");
    private boolean answering;
    private boolean topicMissing;
    private long nextLook = System.nanoTime();

    Broker(KafkaAdmin settings, ProducerFactory<String, String> producers, RideProperties properties) {
        this.settings = settings;
        this.producers = producers;
        this.topics = List.of(properties.topics().requests(), properties.topics().updates(), properties.topics().drivers());
    }

    /** What the jobs see of an outage: one line when it begins, one when it is over. */
    OutageLog log() {
        return log;
    }

    synchronized boolean ready() {
        if (!answering && System.nanoTime() - nextLook >= 0) {
            answering = everyLeaderAnswers();
            nextLook = System.nanoTime() + PAUSE;
        }
        return answering;
    }

    /** Kafka is there, and one of the topics isn't: what {@link #ready} found the last time it looked. */
    synchronized boolean topicMissing() {
        return topicMissing;
    }

    /** A batch wasn't taken: look again before the next one, which goes out with a producer that knows nothing of this one. */
    synchronized void failed(Throwable why) {
        answering = false;
        log.failed(why);
        producers.reset();
    }

    private boolean everyLeaderAnswers() {
        Admin admin = null;
        topicMissing = false;
        try {
            admin = Admin.create(settings.getConfigurationProperties());
            var latest = new HashMap<TopicPartition, OffsetSpec>();
            admin.describeTopics(topics).allTopicNames().get().forEach((topic, description) -> description.partitions()
                    .forEach(partition -> latest.put(new TopicPartition(topic, partition.partition()), OffsetSpec.latest())));
            admin.listOffsets(latest).all().get();
            log.answered();
            return true;
        } catch (ExecutionException | KafkaException e) {
            topicMissing = e.getCause() instanceof UnknownTopicOrPartitionException;
            log.failed(e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (admin != null) {
                admin.close(Duration.ZERO);
            }
        }
    }
}
