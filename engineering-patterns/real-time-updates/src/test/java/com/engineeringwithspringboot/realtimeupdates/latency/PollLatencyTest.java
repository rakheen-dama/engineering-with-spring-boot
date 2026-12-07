package com.engineeringwithspringboot.realtimeupdates.latency;

import com.engineeringwithspringboot.realtimeupdates.client.RoomClient;
import com.engineeringwithspringboot.realtimeupdates.client.Transports;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Episode 2: correct, but not real-time. Expected to FAIL, both ways:
 * <ul>
 *   <li>every second: a message waits up to a second (p99 ~1 s), and 50 idle clients still read
 *       the table 50 times a second;</li>
 *   <li>every 200 ms: latency fits, and the idle cost is 5 reads per client per second.</li>
 * </ul>
 */
@Tag("known-broken")
class PollLatencyTest extends LatencyContractTest {

    private Duration interval = Transports.POLL_INTERVAL;

    @Override
    protected String strategy() {
        return "poll";
    }

    @Override
    protected RoomClient subscribeForLatency(long roomId) {
        return track(Transports.open(strategy(), roomId, this::base, "", interval));
    }

    @Test
    void pollingFasterOnlyMovesTheCostToTheDatabase() throws Exception {
        interval = Duration.ofMillis(200);
        deliversWithinAQuarterSecondAndIdlesForFree();
    }
}
