package com.engineeringwithspringboot.topk.counter.publish;

import com.engineeringwithspringboot.topk.counter.CounterProperties;
import com.engineeringwithspringboot.topk.counter.Stats;
import com.engineeringwithspringboot.topk.counter.store.Counts;
import java.time.InstantSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Episode 2's precomputation (the source's top-K cron), inside the service that owns the counts: every publish
 * interval, each window's top {@code keep} is computed once and sent to {@code topk.snapshots}. However many people
 * read, the databases see one computation per window per interval. A run that fails (a shard down) is skipped;
 * the previous snapshots stay where they are.
 */
@Component
class SnapshotPublisher {

    private static final Logger log = LoggerFactory.getLogger(SnapshotPublisher.class);

    private final Counts counts;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final InstantSource clock;
    private final Stats stats;
    private final CounterProperties properties;

    SnapshotPublisher(Counts counts, KafkaTemplate<String, String> kafka, JsonMapper json, InstantSource clock,
                      Stats stats, CounterProperties properties) {
        this.counts = counts;
        this.kafka = kafka;
        this.json = json;
        this.clock = clock;
        this.stats = stats;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${counter.publish-interval}", initialDelayString = "${counter.publish-interval}")
    void publish() {
        try {
            var now = clock.instant();
            counts.prepare(now);
            for (var window : counts.windows()) {
                var bounds = window.bounds(now);
                var top = counts.top(window, now, properties.keep());
                stats.computed(false);
                var snapshot = new Snapshot(window.key(), bounds.start(), bounds.end(), now, top);
                kafka.send(properties.topics().snapshots(), window.key(), json.writeValueAsString(snapshot));
            }
        } catch (RuntimeException e) {
            log.warn("publish skipped: {}", e.toString());
        }
    }
}
