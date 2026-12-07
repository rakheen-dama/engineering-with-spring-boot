package com.engineeringwithspringboot.scalingwrites.batch;

import com.engineeringwithspringboot.scalingwrites.kafka.TopicIds;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Kafka positions kept in Postgres, in the same transaction as the counts they produced. Each
 * row also records the Kafka topic id it belongs to (see {@link #forgetOtherIncarnations}).
 */
@Component
public class ConsumerOffsets {

    private static final Logger log = LoggerFactory.getLogger(ConsumerOffsets.class);

    private final JdbcClient jdbc;
    private final TopicIds topicIds;

    public ConsumerOffsets(JdbcClient jdbc, TopicIds topicIds) {
        this.jdbc = jdbc;
        this.topicIds = topicIds;
    }

    /**
     * Call when partitions are assigned, before seeking. Offsets stored for an earlier topic of
     * the same name (deleted and created again: a wiped broker, say) would make the writer skip
     * the new topic's first events as "already applied". So they are forgotten, and the new
     * topic is read from its start. Rows from before topic ids were stored adopt the current id.
     */
    public void forgetOtherIncarnations(Collection<String> topics) {
        for (var topic : topics) {
            String id = topicIds.refresh(topic);
            jdbc.sql("UPDATE consumer_offsets SET topic_id = ? WHERE topic = ? AND topic_id IS NULL")
                    .params(id, topic).update();
            int forgotten = jdbc.sql("DELETE FROM consumer_offsets WHERE topic = ? AND topic_id <> ?")
                    .params(topic, id).update();
            if (forgotten > 0) {
                log.warn("{} was recreated (topic id now {}): forgot {} stored offsets from the old topic",
                        topic, id, forgotten);
            }
        }
    }

    /**
     * Inside a transaction: the next offset to apply for each partition, with the row locked.
     * The lock also fences a "zombie" consumer that lost its partition in a rebalance but is
     * still finishing a batch: it waits, then sees the moved offset and skips.
     */
    public Map<TopicPartition, Long> lock(Collection<TopicPartition> partitions) {
        var next = new HashMap<TopicPartition, Long>();
        for (var tp : partitions) {
            jdbc.sql("""
                            INSERT INTO consumer_offsets (topic, partition, next_offset, topic_id) VALUES (?, ?, 0, ?)
                            ON CONFLICT DO NOTHING
                            """)
                    .params(tp.topic(), tp.partition(), topicIds.current(tp.topic())).update();
            next.put(tp, jdbc.sql("""
                            SELECT next_offset FROM consumer_offsets
                            WHERE topic = ? AND partition = ? FOR UPDATE
                            """)
                    .params(tp.topic(), tp.partition()).query(Long.class).single());
        }
        return next;
    }

    public void save(TopicPartition tp, long nextOffset) {
        jdbc.sql("UPDATE consumer_offsets SET next_offset = ? WHERE topic = ? AND partition = ?")
                .params(nextOffset, tp.topic(), tp.partition()).update();
    }

    /** Stored positions for these partitions; partitions never consumed are absent. */
    public Map<TopicPartition, Long> find(Collection<TopicPartition> partitions) {
        var found = new HashMap<TopicPartition, Long>();
        for (var tp : partitions) {
            jdbc.sql("SELECT next_offset FROM consumer_offsets WHERE topic = ? AND partition = ?")
                    .params(tp.topic(), tp.partition()).query(Long.class).optional()
                    .ifPresent(offset -> found.put(tp, offset));
        }
        return found;
    }

    /** Stored positions for every partition of a topic. */
    public Map<Integer, Long> forTopic(String topic) {
        var found = new HashMap<Integer, Long>();
        jdbc.sql("SELECT partition, next_offset FROM consumer_offsets WHERE topic = ?")
                .param(topic)
                .query((rs, _) -> found.put(rs.getInt(1), rs.getLong(2)))
                .list();
        return found;
    }
}
