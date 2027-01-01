package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** One line when an outage begins, one when it is over, and nothing new that is kept quiet. */
@ExtendWith(OutputCaptureExtension.class)
class OutageLogTest {

    private final Map<String, Throwable> away = new ConcurrentSkipListMap<>();
    private final OutageLog outage = new OutageLog(() -> away);

    private static void awaitLines(CapturedOutput output, String... expected) {
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(output.getAll().lines()
                .filter(line -> line.contains("OutageLog")).map(line -> line.replaceFirst("^.*OutageLog\\W*", "")).toList()).isEqualTo(List.of(expected)));
    }

    @Test
    void twoNoticeTheSameOutage(CapturedOutput output) {
        away.put("shard 0", new IllegalStateException("outer", new java.net.ConnectException("Connection refused")));
        away.put("shard 1", new java.io.EOFException());
        for (int round = 0; round < 3; round++) {
            outage.failed("publishing", new IllegalStateException());
            outage.failed("counting", new IllegalStateException());
        }
        outage.goesOn("publishing");
        outage.goesOn("publishing");
        var began = "counting and publishing wait: shard 0 isn't answering (ConnectException: Connection refused), shard 1 isn't answering (EOFException)";
        awaitLines(output, began);
        outage.goesOn("counting");
        outage.goesOn("counting");
        awaitLines(output, began, "counting and publishing go on");
        outage.failed("counting", new IllegalStateException());
        awaitLines(output, began, "counting and publishing go on", began);
    }

    /** One can't go on for a reason of its own, perhaps for days: what goes away meanwhile is still said. */
    @Test
    void somethingElseGoesAwayMeanwhile(CapturedOutput output) {
        outage.failed("publishing", new IllegalStateException("outer", new IllegalArgumentException("too large")));
        var first = "publishing waits, though every shard and Kafka answer (IllegalArgumentException: too large)";
        awaitLines(output, first);
        away.put("Kafka", new IllegalStateException("away"));
        outage.failed("counting", new IllegalStateException());
        awaitLines(output, first, "counting and publishing wait: Kafka isn't answering (IllegalStateException: away)");
    }
}
