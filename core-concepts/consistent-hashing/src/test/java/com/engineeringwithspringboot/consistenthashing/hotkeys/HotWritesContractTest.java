package com.engineeringwithspringboot.consistenthashing.hotkeys;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Episode 4, write-heavy: 9 of 10 requests add a like to the hot counter. */
abstract class HotWritesContractTest extends HotKeyContract {

    @Test
    void writeHeavyHotKeyIsSpreadOverNodes() {
        var counters = options.get(strategy());
        for (int i = 0; i < REQUESTS; i++) {
            counters.increment(ring, i % 10 == 0 ? cold(i / 10 % COLD_COUNTERS) : HOT);
        }

        assertBusiestNodeWithinBound("write-heavy");
        assertThat(counters.count(ring, HOT)).as("likes counted on the hot key").isEqualTo(REQUESTS * 9 / 10);
    }
}
