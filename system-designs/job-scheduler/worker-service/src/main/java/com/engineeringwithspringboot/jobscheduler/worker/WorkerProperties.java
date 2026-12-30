package com.engineeringwithspringboot.jobscheduler.worker;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The options of the episodes, and the settings; what each means is in worker-service.yaml. */
@ConfigurationProperties("worker")
public record WorkerProperties(Visibility visibility, Retry retry, Effects effects, Queues queues,
                               int fastSlots, int slowSlots, Duration visibilityTimeout, Duration longVisibility,
                               Duration lockGrace,
                               List<Duration> backoff, Duration longPoll, Names names, URI outside,
                               Duration connectTimeout, Map<String, Duration> timeouts) {

    /** Episode 8: how long a run stays hidden from the other workers while one has it. */
    public enum Visibility { SHORT, LONG, HEARTBEAT }

    /** Episode 9: how a failed run comes back. */
    public enum Retry { RE_SEND, VISIBILITY }

    /** Episode 10: what keeps a second attempt from having a second effect. */
    public enum Effects { NONE, CHECK_TABLE, IDEMPOTENCY_KEY }

    /** Episode 12: one pool of slots for everything, or one for each class of task. */
    public enum Queues { SHARED, BY_CLASS }

    public record Names(String fast, String slow, String dead, String outcomes) {
    }

    public int attempts() {
        return backoff.size() + 1;
    }
}
