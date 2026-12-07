package com.engineeringwithspringboot.scalingwrites.live;

import com.engineeringwithspringboot.scalingwrites.kafka.Topics;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch;
import com.engineeringwithspringboot.scalingwrites.support.CrashSwitch.Moment;
import java.util.HashMap;
import java.util.List;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Episode 9b: the same write processor as {@link WriteProcessor}, in a Kafka transaction.
 *
 * <p>Read, add up, send the deltas to the root, then commit the deltas AND this batch's input
 * offsets in one Kafka transaction. If the processor dies after sending, the transaction is
 * aborted: the root (reading with {@code isolation.level=read_committed}) never sees those
 * deltas, and the batch is processed again in a new transaction. Each window reaches the root
 * exactly once.
 *
 * <p>Cost: a transaction per window (a few extra round trips to the broker), and the root sees
 * deltas only when the transaction commits.
 */
@Component
class ExactlyOnceWriteProcessor {

    private final ExactlyOnceKafka kafka;
    private final CrashSwitch crashes;

    ExactlyOnceWriteProcessor(ExactlyOnceKafka kafka, CrashSwitch crashes) {
        this.kafka = kafka;
        this.crashes = crashes;
    }

    @KafkaListener(id = "live-write-processors-exactly-once", topics = Topics.LIVE_LIKES_EXACTLY_ONCE,
            containerFactory = "exactlyOnceListenerFactory", concurrency = "4",
            properties = {"fetch.min.bytes=1048576", "fetch.max.wait.ms=200", "max.poll.records=10000"})
    void onWindow(List<String> commentIds) {
        var window = new HashMap<Long, Long>();
        commentIds.forEach(id -> window.merge(Long.parseLong(id), 1L, Long::sum));
        kafka.template().send(Topics.LIVE_ROOT_EXACTLY_ONCE, Deltas.encode(window));
        // Demo knob: die here and the transaction (deltas + input offsets) is rolled back.
        crashes.maybeCrash("live-exactly-once", Moment.AFTER_SEND);
    }
}
