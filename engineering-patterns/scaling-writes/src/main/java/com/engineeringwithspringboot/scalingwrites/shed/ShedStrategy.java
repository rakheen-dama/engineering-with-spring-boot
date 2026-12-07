package com.engineeringwithspringboot.scalingwrites.shed;

import com.engineeringwithspringboot.scalingwrites.ScalingWritesProperties;
import com.engineeringwithspringboot.scalingwrites.engagement.EngagementStrategy;
import com.engineeringwithspringboot.scalingwrites.engagement.MetricsReader;
import com.engineeringwithspringboot.scalingwrites.engagement.OverloadedException;
import com.engineeringwithspringboot.scalingwrites.engagement.WriteResult;
import com.engineeringwithspringboot.scalingwrites.kafka.EngagementEvent;
import com.engineeringwithspringboot.scalingwrites.kafka.EngagementProducer;
import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import org.springframework.stereotype.Component;

/**
 * Episode 5: the batched log from episode 4, behind admission control.
 *
 * <p>A queue only absorbs a burst. Under sustained overload it grows without limit, and every
 * "accepted" write waits longer and longer. So before accepting, look at the backlog:
 * <ul>
 *   <li>above the soft limit, drop views: they are low value, and the next one is coming anyway;</li>
 *   <li>above the hard limit, refuse likes with a 429: the client knows, and can retry.</li>
 * </ul>
 * Nothing we accept is ever dropped. What we shed, we say we shed.
 */
@Component("shed")
public class ShedStrategy implements EngagementStrategy {

    private final EngagementProducer producer;
    private final MetricsReader reader;
    private final LagMonitor lag;
    private final long softLag;
    private final long hardLag;

    public ShedStrategy(EngagementProducer producer, MetricsReader reader, LagMonitor lag,
                        ScalingWritesProperties props) {
        this.producer = producer;
        this.reader = reader;
        this.lag = lag;
        this.softLag = props.shed().softLag();
        this.hardLag = props.shed().hardLag();
    }

    @Override
    public WriteResult like(long postId) {
        long backlog = lag.lag(Topics.SHED);
        if (backlog > hardLag) {
            throw new OverloadedException("Backlog of " + backlog + " events; try again shortly");
        }
        producer.send(Topics.SHED, EngagementEvent.like(postId));
        return WriteResult.ACCEPTED;
    }

    @Override
    public WriteResult view(long postId) {
        if (lag.lag(Topics.SHED) > softLag) return WriteResult.SHED;
        producer.send(Topics.SHED, EngagementEvent.view(postId));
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
