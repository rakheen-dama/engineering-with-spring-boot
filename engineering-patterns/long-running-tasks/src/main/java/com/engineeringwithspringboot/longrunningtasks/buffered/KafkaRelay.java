package com.engineeringwithspringboot.longrunningtasks.buffered;

import com.engineeringwithspringboot.longrunningtasks.LongTasksProperties;
import com.engineeringwithspringboot.longrunningtasks.demo.FailureInjector;
import com.engineeringwithspringboot.longrunningtasks.queue.JobQueue;
import com.engineeringwithspringboot.longrunningtasks.queue.Pipeline;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Episode 8: drains Kafka into Redis, at the pace the workers drain Redis.
 *
 * <ol>
 *   <li>Wait while Redis already has {@code window} jobs waiting. The backlog stays in Kafka.</li>
 *   <li>Push the id to Redis. If Redis is down, this throws, and the record is retried until it works.</li>
 *   <li>Return. Only then is the record's offset committed ({@code ack-mode: record}).</li>
 * </ol>
 * A relay that dies between 2 and 3 pushes the id again when the record is redelivered. The
 * queue skips a copy of a job someone holds, and the claim skips a finished one.
 *
 * <p>Slack throttled its relay with a rate limit that operators could change at runtime. This
 * one targets a queue depth instead, which follows the workers' speed by itself. One listener
 * thread: like Slack's one relay per topic, so there is one throttle to reason about.
 */
@Component
class KafkaRelay {

    private final JobQueue queue;
    private final FailureInjector failures;
    private final LongTasksProperties properties;

    KafkaRelay(JobQueue queue, FailureInjector failures, LongTasksProperties properties) {
        this.queue = queue;
        this.failures = failures;
        this.properties = properties;
    }

    @KafkaListener(id = "buffered-relay", topics = "${longtasks.buffered.topic}", concurrency = "1",
            autoStartup = "${longtasks.workers.enabled:true}",
            properties = {"max.poll.records=50", "max.poll.interval.ms=600000"})
    void relay(String jobId) throws InterruptedException {
        while (queue.depth("buffered", Pipeline.DEFAULT_QUEUE) >= properties.buffered().window()) {
            Thread.sleep(properties.workers().pollInterval()); // the workers are behind: leave it in Kafka
        }
        long id = Long.parseLong(jobId);
        queue.push("buffered", Pipeline.DEFAULT_QUEUE, id);
        failures.afterRelayPush(id); // demo knob: die before the offset is committed
    }
}
