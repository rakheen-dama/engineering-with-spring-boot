package com.engineeringwithspringboot.flink.scaling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 8: traffic grows, the job goes from 2 to 4 subtasks while a window is open. The counts of that
 * window must come out whole. The topic has 4 partitions, so 4 source subtasks all have work.
 */
public abstract class RescaleContractTest extends FlinkTestSupport {

    static final int USERS = 8;

    @Autowired Map<String, Rescaler> strategies;
    @Autowired Map<String, ClickJob> clickJobs;

    protected abstract String strategy();

    @Test
    void anOpenWindowSurvivesRescaling() {
        newRun(strategy(), 4);
        start(clickJobs.get("tumbling"));

        for (int u = 0; u < USERS; u++) send(click("user-" + u, minutes(1)), click("user-" + u, minutes(2)));
        await().atMost(Duration.ofSeconds(30)).until(() -> rest.sum(job, "count per user", "numRecordsIn") == produced);
        flink.checkpoint(job);
        await().atMost(Duration.ofSeconds(30)).until(() -> producer.lag(ctx.groupId(), ctx.topic()) == 0);

        job = strategies.get(strategy()).rescale(job, 4);

        for (int u = 0; u < USERS; u++) send(click("user-" + u, minutes(3)));
        tick(minutes(5).plusSeconds(11));

        var expected = new HashMap<String, Long>();
        for (int u = 0; u < USERS; u++) expected.put(at("user-" + u, minutes(0)), 3L);
        await().atMost(Duration.ofSeconds(30)).pollDelay(Duration.ofSeconds(1)).untilAsserted(() ->
                assertThat(windowCounts()).as("window_counts after rescaling to 4 (restored from: %s)",
                        rest.checkpoints(job).at("/latest/restored")).isEqualTo(expected));
        assertThat(rest.vertex(job, "count per user").get("parallelism").asInt())
                .as("window operator parallelism, as Flink reports it").isEqualTo(4);
    }
}
