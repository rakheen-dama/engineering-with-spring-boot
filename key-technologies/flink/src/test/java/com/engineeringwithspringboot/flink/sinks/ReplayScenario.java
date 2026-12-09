package com.engineeringwithspringboot.flink.sinks;

import com.engineeringwithspringboot.flink.FlinkTestSupport;
import java.util.Map;

/**
 * Episode 7's timeline, shared by both contracts. A checkpoint after window 1; window 2 reaches the
 * sink; every TaskManager dies; Flink restores the checkpoint and replays window 2's clicks.
 */
abstract class ReplayScenario extends FlinkTestSupport {

    static final Map<String, Long> EXPECTED = Map.of(
            at("alice", minutes(0)), 3L, at("bob", minutes(0)), 2L,
            at("alice", minutes(5)), 4L,
            at("alice", minutes(10)), 1L, at("bob", minutes(10)), 1L);

    /** Window 1 (10:00): alice 3, bob 2. The window fires when the tick moves event time past 10:05:10. */
    void sendWindow1() {
        for (int i = 0; i < 3; i++) send(click("alice", minutes(1).plusSeconds(i)));
        for (int i = 0; i < 2; i++) send(click("bob", minutes(2).plusSeconds(i)));
        tick(minutes(5).plusSeconds(11));
    }

    /** Window 2 (10:05): alice 4. */
    void sendWindow2() {
        for (int i = 0; i < 4; i++) send(click("alice", minutes(6).plusSeconds(i)));
        tick(minutes(10).plusSeconds(11));
    }

    /** Window 3 (10:10), sent after recovery: once it is out, the replay of window 2 is done. */
    void sendWindow3() {
        send(click("alice", minutes(11)), click("bob", minutes(11)));
        tick(minutes(15).plusSeconds(11));
    }
}
