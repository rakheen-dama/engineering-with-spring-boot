package com.engineeringwithspringboot.scalingwrites.live;

import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Episode 9, broken: every like goes straight to the root. The root is a single consumer (it
 * owns the one merged view), so its input grows with the number of likes, and it falls behind
 * first. Correct, but it does not scale.
 */
@Component("live-flat")
public class FlatLiveLikes implements LiveLikesStrategy {

    private final KafkaTemplate<String, String> kafka;

    public FlatLiveLikes(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public void like(long commentId) {
        Send.await(kafka.send(Topics.LIVE_ROOT_FLAT, Long.toString(commentId), commentId + ":1"));
    }

    @Override
    public String rootTopic() {
        return Topics.LIVE_ROOT_FLAT;
    }
}
