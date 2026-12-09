package com.engineeringwithspringboot.flink.sinks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.flink.pipeline.ClickJob;
import com.engineeringwithspringboot.flink.pipeline.WindowCount;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 7: a transactional Kafka sink. A read_committed consumer must see each window exactly once,
 * although the log also holds the aborted first attempt of window 2.
 */
public abstract class KafkaTransactionContractTest extends ReplayScenario {

    @Autowired Map<String, ClickJob> strategies;

    protected abstract String strategy();

    @Test
    void readCommittedSeesEveryWindowOnce() throws Exception {
        newRun(strategy());
        producer.createTopic(KafkaTransactionalCount.outputTopic(ctx), 1);
        start(strategies.get(strategy()));

        sendWindow1();
        await().atMost(Duration.ofSeconds(30)).until(() -> read("read_uncommitted").size() == 2);
        assertThat(read("read_committed")).as("visible before the checkpoint commits").isEmpty();
        flink.checkpoint(job);   // phase two: the transaction holding window 1 commits

        sendWindow2();
        await().atMost(Duration.ofSeconds(30)).until(() -> read("read_uncommitted").size() == 3);

        crashAndRecover();       // window 2's open transaction is aborted; window 2 is replayed
        sendWindow3();
        await().atMost(Duration.ofSeconds(30)).until(() -> read("read_uncommitted").size() == 6);
        flink.checkpoint(job);   // commits the replayed window 2 and window 3

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            var committed = read("read_committed");
            assertThat(committed).as("records a read_committed consumer sees").hasSize(EXPECTED.size());
            assertThat(asMap(committed)).isEqualTo(EXPECTED);
        });
        assertThat(read("read_uncommitted"))
                .as("the log also keeps the aborted attempt; read_uncommitted sees it").hasSize(EXPECTED.size() + 1);
    }

    private static Map<String, Long> asMap(List<WindowCount> counts) {
        var map = new TreeMap<String, Long>();
        counts.forEach(c -> map.put(c.key() + "@" + java.time.Instant.ofEpochMilli(c.windowStart()), c.clicks()));
        return map;
    }

    /** Window results on the output topic, read with the given isolation level; ticks left out. */
    private List<WindowCount> read(String isolation) {
        return readTopic(KafkaTransactionalCount.outputTopic(ctx), isolation).stream()
                .map(WindowCountSchema::parse)
                .filter(count -> !count.key().startsWith("~"))
                .toList();
    }
}
