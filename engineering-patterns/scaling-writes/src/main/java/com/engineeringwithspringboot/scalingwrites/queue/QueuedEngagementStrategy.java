package com.engineeringwithspringboot.scalingwrites.queue;

import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.MetricsReader;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import com.engineeringwithspringboot.scalingwrites.kafka.EngagementEvent;
import com.engineeringwithspringboot.scalingwrites.kafka.EngagementProducer;
import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import org.springframework.stereotype.Component;

/**
 * Episode 3: accept the write into Kafka, apply it to Postgres later ({@link QueuedWriter}).
 *
 * <p>The request is done once Kafka has the event (acks=all), which needs no database
 * connection, so a burst no longer queues up on the connection pool. The caller gets
 * ACCEPTED, not STORED: the count catches up a moment later.
 *
 * <p>Gap: the consumer still makes one transaction per event, so it drains no faster than
 * episode 2 wrote. Episode 4 fixes that.
 */
@Component("queued")
public class QueuedEngagementStrategy implements EngagementStrategy {

    private final EngagementProducer producer;
    private final MetricsReader reader;

    public QueuedEngagementStrategy(EngagementProducer producer, MetricsReader reader) {
        this.producer = producer;
        this.reader = reader;
    }

    @Override
    public WriteResult like(long postId) {
        producer.send(Topics.QUEUED, EngagementEvent.like(postId));
        return WriteResult.ACCEPTED;
    }

    @Override
    public WriteResult view(long postId) {
        producer.send(Topics.QUEUED, EngagementEvent.view(postId));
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
