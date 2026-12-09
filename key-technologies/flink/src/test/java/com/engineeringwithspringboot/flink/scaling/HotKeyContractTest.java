package com.engineeringwithspringboot.flink.scaling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 8: 4 subtasks, and 90% of the clicks are for one viral ad. Counts per ad must be right, and
 * no window subtask may receive more than half the clicks (per-subtask numRecordsIn, Flink metric).
 */
public abstract class HotKeyContractTest extends FlinkTestSupport {

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void aViralAdIsCountedByAllSubtasks() {
        newRun(strategy(), 4);
        job = jobs.start(strategies.get(strategy()), ctx, 4, null);

        var clicks = new ArrayList<Click>();
        var expected = new HashMap<String, Long>();
        for (int i = 0; i < 4_000; i++) {
            var ad = i % 10 == 0 ? "ad-" + (i / 10 % 8) : "ad-viral";
            // Fixed ids: salting hashes the click id, so the spread over subtasks is the same every run.
            clicks.add(click("click-" + i, "user-" + (i % 50), ad, seconds(i % 280)));
            expected.merge(at(ad, minutes(0)), 1L, Long::sum);
        }
        send(clicks);
        tick(minutes(5).plusSeconds(11));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(windowCounts()).as("clicks per ad (Flink: source sent %d of %d records; late records dropped: %s)",
                        rest.sum(job, "Source: clicks", "numRecordsOut"), produced, lateDropped()).isEqualTo(expected));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            var perSubtask = rest.perSubtask(job, "count per ad", "numRecordsIn");
            long busiest = perSubtask.stream().mapToLong(Long::longValue).max().orElseThrow();
            assertThat(perSubtask.stream().mapToLong(Long::longValue).sum()).isEqualTo(produced);
            assertThat(busiest).as("records into the busiest 'count per ad' subtask, of %d; per subtask %s",
                    produced, perSubtask).isLessThan(produced / 2);
        });
    }

    /** numLateRecordsDropped of each window stage in this job, by vertex. */
    private Map<String, Long> lateDropped() {
        var dropped = new java.util.TreeMap<String, Long>();
        for (var vertex : rest.job(job).get("vertices")) {
            var name = vertex.get("name").asString();
            for (var metric : rest.metricNames(job, name)) {
                if (metric.endsWith(".numLateRecordsDropped")) dropped.put(metric, rest.sum(job, name, metric));
            }
        }
        return dropped;
    }
}
