package com.engineeringwithspringboot.consistenthashing.hotkeys;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Episode 4, read-heavy: 9 of 10 requests read the hot counter. */
abstract class HotReadsContractTest extends HotKeyContract {

    @Test
    void readHeavyHotKeyIsSpreadOverNodes() {
        var counters = options.get(strategy());
        for (int i = 0; i < SETUP_LIKES; i++) counters.increment(ring, HOT);
        for (int c = 0; c < COLD_COUNTERS; c++) counters.increment(ring, cold(c));
        nodes.resetStats();

        for (int i = 0; i < REQUESTS; i++) {
            long count = i % 10 == 0 ? counters.count(ring, cold(i / 10 % COLD_COUNTERS)) : counters.count(ring, HOT);
            assertThat(count).isEqualTo(i % 10 == 0 ? 1 : SETUP_LIKES);
        }

        assertBusiestNodeWithinBound("read-heavy");
    }
}
