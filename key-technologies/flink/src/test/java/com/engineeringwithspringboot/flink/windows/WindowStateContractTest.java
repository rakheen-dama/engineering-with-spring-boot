package com.engineeringwithspringboot.flink.windows;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import com.engineeringwithspringboot.flink.clicks.Click;
import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 5: an open 5-minute window for 20 users. Window state, as Flink reports it in checkpoint
 * statistics, must depend on how many users there are, not on how many clicks they made.
 */
public abstract class WindowStateContractTest extends FlinkTestSupport {

    static final int USERS = 20;

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void windowStateDoesNotGrowWithTraffic() {
        newRun(strategy());
        start(strategies.get(strategy()));

        sendClicks(2_000);
        long small = checkpointedWindowState();
        sendClicks(18_000);
        long large = checkpointedWindowState();

        assertThat(large)
                .as("window state after 20,000 clicks vs %d bytes after 2,000 (checkpoint state_size)", small)
                .isLessThan(small * 2);

        tick(minutes(5).plusSeconds(11));
        await().atMost(Duration.ofSeconds(30)).until(() -> totalCounted() == 20_000);
    }

    /** All clicks fall in the 10:00 window, which stays open: nothing is emitted yet. */
    private void sendClicks(int n) {
        var clicks = new ArrayList<Click>(n);
        for (int i = 0; i < n; i++) clicks.add(click("user-" + (i % USERS), seconds(i % 280)));
        send(clicks);
    }

    /** Waits until the window has every click, checkpoints, and returns the window vertex's state size. */
    private long checkpointedWindowState() {
        await().atMost(Duration.ofSeconds(30)).until(() -> rest.sum(job, "count per user", "numRecordsIn") == produced);
        long checkpoint = flink.checkpoint(job);
        return rest.stateSize(job, checkpoint, "count per user");
    }
}
