package com.engineeringwithspringboot.realtimeupdates.latency;

import com.engineeringwithspringboot.realtimeupdates.client.RoomClient;
import com.engineeringwithspringboot.realtimeupdates.support.PgReads;
import com.engineeringwithspringboot.realtimeupdates.support.RoomContractSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * "Real-time", as two rules that hold together:
 * <ol>
 *   <li>50 subscribers, 20 messages 100 ms apart: p99 from POST to arrival is at most 250 ms;</li>
 *   <li>then 5 s with nothing happening: at most 0.1 reads of {@code messages} per client per
 *       second, as Postgres counts them. A connected client that is waiting should cost
 *       (almost) nothing.</li>
 * </ol>
 * Polling can pass either rule by choosing its interval, never both.
 *
 * <p>Tagged {@code timing}: rule 1 is a wall-clock bound, so it runs in {@code timingTest}, on its own in CI. Under
 * CPU contention a stalled JVM misses it for every client at once (2 CPUs with all cores busy: p99 34-370 ms over
 * 30 rounds, against 15-61 ms on a quiet machine).
 */
@Tag("timing")
public abstract class LatencyContractTest extends RoomContractSupport {

    static final int CLIENTS = 50;
    static final int MESSAGES = 20;
    static final Duration P99_BUDGET = Duration.ofMillis(250);
    static final double IDLE_READS_PER_CLIENT_SECOND = 0.1;
    static final Duration IDLE = Duration.ofSeconds(5);

    @Autowired
    DataSource dataSource;

    protected RoomClient subscribeForLatency(long roomId) {
        return subscribe(roomId);
    }

    @Test
    void deliversWithinAQuarterSecondAndIdlesForFree() throws Exception {
        long room = newRoom();
        var clients = new ArrayList<RoomClient>();
        for (int i = 0; i < CLIENTS; i++) clients.add(subscribeForLatency(room));
        for (var client : clients) client.awaitConnected();
        if (!strategy().startsWith("poll")) eventually(Duration.ofSeconds(5), () -> subscribers(base(), room) == CLIENTS);

        var sentAt = new HashMap<String, Long>();
        for (int i = 0; i < MESSAGES; i++) {
            var body = "m%d-%d".formatted(room, i);
            sentAt.put(body, System.nanoTime());
            post(room, body);
            sleep(Duration.ofMillis(100));
        }
        eventually(Duration.ofSeconds(10), () -> clients.stream().allMatch(c -> sentAt.keySet().stream().allMatch(c::has)));
        var p99 = p99(clients, sentAt);

        sleep(Duration.ofSeconds(1)); // let the last round settle before the idle window opens
        long before = PgReads.messagesTableReads(dataSource);
        sleep(IDLE);
        long after = PgReads.messagesTableReads(dataSource);
        double idleReads = (after - before) / (CLIENTS * (double) IDLE.toSeconds());

        var softly = new SoftAssertions();
        softly.assertThat(p99).as("p99 delivery latency").isLessThanOrEqualTo(P99_BUDGET);
        softly.assertThat(idleReads).as("idle reads of messages per client per second (%d reads in %ss)", after - before, IDLE.toSeconds())
                .isLessThanOrEqualTo(IDLE_READS_PER_CLIENT_SECOND);
        softly.assertAll();
    }

    /** A message that never arrived counts as a minute late. */
    private static Duration p99(List<RoomClient> clients, Map<String, Long> sentAt) {
        var latencies = new ArrayList<Long>();
        for (var client : clients) {
            sentAt.forEach((body, sent) -> latencies.add(client.receivedAtNanos(body).map(at -> at - sent).orElse(60_000_000_000L)));
        }
        latencies.sort(null);
        return Duration.ofNanos(latencies.get((int) Math.ceil(latencies.size() * 0.99) - 1));
    }
}
