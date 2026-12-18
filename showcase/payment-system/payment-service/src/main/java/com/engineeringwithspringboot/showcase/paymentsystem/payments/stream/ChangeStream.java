package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataAccessException;
import org.springframework.kafka.KafkaException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

/**
 * Gets the change stream going and keeps it so, in a thread of its own: payments need neither Kafka nor Kafka Connect,
 * so nothing here holds up a start or a request. Each turn declares the topics and registers the connector if that
 * hasn't happened yet, looks at the connector, and restarts whatever of it failed.
 * <p>
 * One exception: the very first start isn't ready before Connect has saved a position ({@link ChangeStreamStart}).
 */
@Component
class ChangeStream implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ChangeStream.class);
    private static final Duration SOON = Duration.ofSeconds(1);

    /** @param problem null when the connector and its task run */
    record Seen(String problem, Instant at) {
    }

    private final PaymentsProperties.ChangeStream properties;
    private final KafkaConnect connect;
    private final StreamTopics topics;
    private final ReplicationSlot slot;

    private volatile Thread loop;
    private volatile Seen seen;
    private volatile boolean started;
    private boolean topicsDeclared;
    private boolean registered;

    ChangeStream(PaymentsProperties properties, KafkaConnect connect, StreamTopics topics, ReplicationSlot slot) {
        this.properties = properties.changeStream();
        this.connect = connect;
        this.topics = topics;
        this.slot = slot;
    }

    /** What the last turn saw; null before the first, or when the connector isn't ours to register. */
    Seen seen() {
        return seen;
    }

    /** Whether a position of this stream was ever saved, by this process or one before it. */
    boolean started() {
        return started;
    }

    @Override
    public void start() {
        topicsDeclared = !properties.createTopics();
        started = slot.startedBefore();
        if (properties.createTopics() || properties.registerConnector()) {
            loop = Thread.ofVirtual().name("change-stream").start(this::run);
        }
    }

    @Override
    public void stop() {
        var thread = loop;
        loop = null;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return loop != null;
    }

    private void run() {
        while (!Thread.currentThread().isInterrupted()) {
            var problem = turn();
            if (problem == null && !properties.registerConnector()) {
                seen = null;                               // the topics were all there was to do
                return;
            }
            note(problem);
            try {
                Thread.sleep(started ? properties.checkInterval() : SOON);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void note(String problem) {
        var before = seen;
        seen = new Seen(problem, Instant.now());
        if (problem != null && (before == null || !problem.equals(before.problem()))) {
            log.warn("change stream: {}", problem);
        } else if (problem == null && (before == null || before.problem() != null)) {
            log.info("change stream: connector {} is running", properties.connector());
        }
    }

    /** What is wrong, or null. */
    private String turn() {
        try {
            if (!topicsDeclared) {
                topics.declare();
                topicsDeclared = true;
            }
            return properties.registerConnector() ? connector() : null;
        } catch (RestClientException e) {
            return "Kafka Connect doesn't answer";
        } catch (KafkaException e) {
            return "Kafka doesn't answer";
        } catch (DataAccessException e) {
            return "the database doesn't answer";
        } catch (RuntimeException e) {
            log.error("change stream: unexpected error", e);
            return "unexpected error";
        }
    }

    private String connector() {
        if (!registered) {
            if (connect.register(ConnectorConfig.of(properties))) {
                log.info("change stream: connector {} registered", properties.connector());
            }
            registered = true;
        }
        var status = connect.status().orElse(null);
        if (status == null) {
            registered = false;                             // not there yet, or deleted: register it again
            return "connector not registered";
        }
        if (status.failed()) {
            connect.restartFailed();
            return "connector failed";
        }
        if (!status.running()) {
            return "connector down";
        }
        if (!started && connect.positionSaved()) {
            slot.started();
            started = true;
            log.info("change stream: first position saved");
        }
        return null;
    }
}
