package com.engineeringwithspringboot.scalingwrites.hotkey;

import com.engineeringwithspringboot.scalingwrites.ScalingWritesProperties;
import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.MetricsReader;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import com.engineeringwithspringboot.scalingwrites.kafka.EngagementEvent;
import com.engineeringwithspringboot.scalingwrites.kafka.EngagementProducer;
import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.kafka.common.utils.Utils;
import org.springframework.stereotype.Component;

/**
 * Episode 8: a viral post. Keyed by post id, all its likes land on ONE partition, so one
 * consumer does all the work while the others idle, however many partitions there are.
 *
 * <p>Once a post is hot ({@link HotKeyDetector}), each like picks one of k slots, and slot i goes
 * to partition (home + i). The batch consumer adds slot i's likes to the post's row in
 * {@code post_like_slots}, so k consumers never wait on the same row. Readers always add up
 * every slot ({@code MetricsReader}), so nobody has to be told the post was split.
 *
 * <p>Works for anything you can add up (likes, views, balances); not for a value that must be
 * changed as a whole, like a profile.
 */
@Component("hot-split")
public class HotSplitStrategy implements EngagementStrategy {

    private final EngagementProducer producer;
    private final MetricsReader reader;
    private final HotKeyDetector detector;
    private final int slots;

    public HotSplitStrategy(EngagementProducer producer, MetricsReader reader, HotKeyDetector detector,
                            ScalingWritesProperties props) {
        this.producer = producer;
        this.reader = reader;
        this.detector = detector;
        this.slots = props.hotKey().slots();
    }

    @Override
    public WriteResult like(long postId) {
        var event = EngagementEvent.like(postId);
        if (!detector.recordAndCheck(postId)) {
            producer.send(Topics.HOT_SPLIT, event);
            return WriteResult.ACCEPTED;
        }
        int partitions = producer.partitions(Topics.HOT_SPLIT);
        int slot = ThreadLocalRandom.current().nextInt(slots);
        int partition = (homePartition(postId, partitions) + slot) % partitions;
        producer.send(Topics.HOT_SPLIT, partition, postId + "#" + slot, event);
        return WriteResult.ACCEPTED;
    }

    @Override
    public WriteResult view(long postId) {
        producer.send(Topics.HOT_SPLIT, EngagementEvent.view(postId));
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

    /** The partition Kafka's default partitioner picks for the plain key (murmur2 of the bytes). */
    private static int homePartition(long postId, int partitions) {
        return Utils.toPositive(Utils.murmur2(Long.toString(postId).getBytes(StandardCharsets.UTF_8))) % partitions;
    }
}
