package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import com.engineeringwithspringboot.showcase.strava.leaderboard.LeaderboardProperties;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.listener.ConsumerAwareRebalanceListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Notices a topic that was made anew (contracts/events.md): the group's old position says nothing about it, and Kafka's client
 * may go on there. Postgres remembers, for every partition, the id of the topic that its position belongs to. Where that is
 * another one, the position is put back to the beginning. The versions make reading again harmless.
 *
 * <p>That happens in one place, when a partition is assigned: there the consumer is ours alone, so the new position is written
 * down in Kafka before the new id is remembered. A crash in between only means doing it again. A listener that runs already is
 * started again to get there.
 */
@Component
class ReadTopics implements ConsumerAwareRebalanceListener {

    private static final Logger log = LoggerFactory.getLogger(ReadTopics.class);

    private final KafkaAdmin kafka;
    private final KafkaListenerEndpointRegistry listeners;
    private final JdbcClient db;
    private final String topic;

    ReadTopics(KafkaAdmin kafka, KafkaListenerEndpointRegistry listeners, JdbcClient db, LeaderboardProperties properties) {
        this.kafka = kafka;
        this.listeners = listeners;
        this.db = db;
        this.topic = properties.topics().activities();
    }

    @Override
    public void onPartitionsAssigned(Consumer<?, ?> consumer, Collection<TopicPartition> partitions) {
        try {
            var id = currentId();
            var others = ofAnotherTopic(id, partitions);
            if (others.isEmpty()) {
                return;
            }
            consumer.seekToBeginning(others);
            var beginning = new HashMap<TopicPartition, OffsetAndMetadata>();
            others.forEach(partition -> beginning.put(partition, new OffsetAndMetadata(consumer.position(partition))));
            consumer.commitSync(beginning);
            others.forEach(partition -> remember(id, partition));
            log.info("reading {} from the beginning: it is new to us, or was made anew", others);
        } catch (RuntimeException e) {
            log.warn("can't tell whether {} was made anew; looking again soon ({})", partitions, e.getClass().getSimpleName());
        }
    }

    @Scheduled(fixedDelay = 5_000)
    void look() {
        var listener = listeners.getListenerContainer(ActivityListener.ID);
        if (listener == null || !listener.isRunning()) {
            return;
        }
        boolean anew;
        try {
            anew = !ofAnotherTopic(currentId(), List.copyOf(listener.getAssignedPartitions())).isEmpty();
        } catch (RuntimeException e) {
            return;                                                         // Kafka or Postgres is away, which others say
        }
        if (anew) {
            listener.stop();
            listener.start();
        }
    }

    private String currentId() {
        return kafka.describeTopics(topic).get(topic).topicId().toString();
    }

    private List<TopicPartition> ofAnotherTopic(String id, Collection<TopicPartition> partitions) {
        Map<Integer, String> known = new HashMap<>();
        db.sql("SELECT partition, topic_id FROM read_topics WHERE topic = ?").param(topic)
                .query(row -> { known.put(row.getInt(1), row.getString(2)); });
        return partitions.stream().filter(partition -> !id.equals(known.get(partition.partition()))).toList();
    }

    private void remember(String id, TopicPartition partition) {
        db.sql("""
                INSERT INTO read_topics (topic, partition, topic_id) VALUES (?, ?, ?)
                ON CONFLICT (topic, partition) DO UPDATE SET topic_id = excluded.topic_id""")
                .params(topic, partition.partition(), id).update();
    }
}
