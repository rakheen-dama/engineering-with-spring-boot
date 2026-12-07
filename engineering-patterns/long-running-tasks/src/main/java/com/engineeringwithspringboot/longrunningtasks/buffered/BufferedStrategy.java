package com.engineeringwithspringboot.longrunningtasks.buffered;

import com.engineeringwithspringboot.longrunningtasks.idempotent.IdempotentStrategy;
import com.engineeringwithspringboot.longrunningtasks.queue.QueueParts;
import com.engineeringwithspringboot.longrunningtasks.queue.QueuedExportStrategy;
import java.util.concurrent.ExecutionException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Episode 8, the capstone, after Slack's job queue: absorb a burst instead of refusing it.
 * The id goes to Kafka, not to Redis. Kafka keeps the backlog on disk, bounded by retention
 * rather than by memory. The {@link KafkaRelay} moves ids into Redis only while Redis has
 * fewer than {@code window} waiting, so Redis holds just the short queue that workers are
 * draining. Workers, leases, the dead-letter queue and idempotency keys are episode 5's,
 * unchanged.
 */
@Component("buffered")
public class BufferedStrategy extends QueuedExportStrategy {

    private final KafkaTemplate<String, String> kafka;

    public BufferedStrategy(QueueParts parts, KafkaTemplate<String, String> kafka) {
        super("buffered", parts, IdempotentStrategy.pipeline(parts));
        this.kafka = kafka;
    }

    /**
     * Returns once Kafka has the id ({@code acks=all}). If Kafka refuses it, this throws, and
     * {@code handOff} leaves the job to the sweeper. So a 202 always means the job is saved in
     * Postgres; Kafka has the id either already or once the sweeper sends it again.
     */
    @Override
    protected void dispatch(String queue, long jobId) {
        String id = Long.toString(jobId);
        try {
            kafka.send(parts.properties().buffered().topic(), id, id).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Kafka did not take job " + jobId, e.getCause());
        }
    }
}
