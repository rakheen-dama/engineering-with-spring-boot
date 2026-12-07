package com.engineeringwithspringboot.scalingwrites.batch;

import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.MetricsReader;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import com.engineeringwithspringboot.scalingwrites.kafka.EngagementEvent;
import com.engineeringwithspringboot.scalingwrites.kafka.EngagementProducer;
import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import org.springframework.stereotype.Component;

/**
 * Episode 4, the durable version: the log is the buffer. A like is acknowledged once Kafka has
 * it, and {@link BatchWriter} folds whatever arrived in each 100 ms window into one UPDATE per
 * post. If the writer dies, the events are still in Kafka and the offsets in Postgres say
 * exactly where to resume.
 *
 * <p>Gap: nothing stops the backlog from growing if load stays above what Postgres can drain.
 * That is episode 5.
 */
@Component("batch-log")
public class BatchLogStrategy implements EngagementStrategy {

    private final EngagementProducer producer;
    private final MetricsReader reader;

    public BatchLogStrategy(EngagementProducer producer, MetricsReader reader) {
        this.producer = producer;
        this.reader = reader;
    }

    @Override
    public WriteResult like(long postId) {
        producer.send(Topics.BATCH_LOG, EngagementEvent.like(postId));
        return WriteResult.ACCEPTED;
    }

    @Override
    public WriteResult view(long postId) {
        producer.send(Topics.BATCH_LOG, EngagementEvent.view(postId));
        return WriteResult.ACCEPTED;
    }

    @Override
    public long likes(long postId) {
        return reader.likes(postId);
    }

    @Override
    public long views(long postId) {
        return reader.views(postId);
    }
}
