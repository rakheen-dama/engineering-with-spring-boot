package com.engineeringwithspringboot.scalingwrites.live;

import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Episode 9, the fix: likes go to a layer of write processors first, partitioned by comment
 * ({@link WriteProcessor}). Each one adds up its comments over a short window and sends the
 * root one message per window. The root's input now grows with windows x processors, not with
 * likes. Fan-in reduced on the way up; {@link BroadcastNodes} reduce fan-out on the way down.
 */
@Component("live-hierarchical")
public class HierarchicalLiveLikes implements LiveLikesStrategy {

    private final KafkaTemplate<String, String> kafka;

    public HierarchicalLiveLikes(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public void like(long commentId) {
        Send.await(kafka.send(Topics.LIVE_LIKES, Long.toString(commentId), Long.toString(commentId)));
    }

    @Override
    public String rootTopic() {
        return Topics.LIVE_ROOT_HIERARCHICAL;
    }
}
