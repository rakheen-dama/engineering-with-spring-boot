package com.engineeringwithspringboot.scalingwrites.live;

import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch.Moment;
import java.util.HashMap;
import java.util.List;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Episode 9, layer one. Each consumer thread is one write processor: it owns some partitions of
 * {@code live.likes} (so some comments), adds up what arrived in a 200 ms window, and forwards
 * one message of deltas to the root.
 *
 * <p>Delivery to the root is at-least-once: a processor that dies after sending but before its
 * offsets are committed sends that window again, and the root adds it twice. Episode 9b
 * ({@link ExactlyOnceWriteProcessor}) closes that with Kafka transactions.
 */
@Component
class WriteProcessor {

    private final KafkaTemplate<String, String> kafka;
    private final CrashSwitch crashes;

    WriteProcessor(KafkaTemplate<String, String> kafka, CrashSwitch crashes) {
        this.kafka = kafka;
        this.crashes = crashes;
    }

    @KafkaListener(id = "live-write-processors", topics = Topics.LIVE_LIKES, batch = "true", concurrency = "4",
            properties = {"fetch.min.bytes=1048576", "fetch.max.wait.ms=200", "max.poll.records=10000"})
    void onWindow(List<String> commentIds) {
        var window = new HashMap<Long, Long>();
        commentIds.forEach(id -> window.merge(Long.parseLong(id), 1L, Long::sum));
        Send.await(kafka.send(Topics.LIVE_ROOT_HIERARCHICAL, Deltas.encode(window)));
        // Demo knob: die here and the batch is delivered again, so the same deltas are sent twice.
        crashes.maybeCrash("live-hierarchical", Moment.AFTER_SEND);
    }
}
