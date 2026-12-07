package com.engineeringwithspringboot.scalingwrites.live;

import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Episode 9b: {@code live-hierarchical} with exactly-once write processors
 * ({@link ExactlyOnceWriteProcessor}). The viewer-facing side is unchanged: a like is
 * acknowledged once Kafka has it.
 */
@Component("live-exactly-once")
public class ExactlyOnceLiveLikes implements LiveLikesStrategy {

    private final KafkaTemplate<String, String> kafka;

    public ExactlyOnceLiveLikes(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public void like(long commentId) {
        Send.await(kafka.send(Topics.LIVE_LIKES_EXACTLY_ONCE, Long.toString(commentId), Long.toString(commentId)));
    }

    @Override
    public String rootTopic() {
        return Topics.LIVE_ROOT_EXACTLY_ONCE;
    }
}
