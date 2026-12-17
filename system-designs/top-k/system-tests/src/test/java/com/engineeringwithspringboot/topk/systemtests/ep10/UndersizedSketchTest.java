package com.engineeringwithspringboot.topk.systemtests.ep10;

import org.junit.jupiter.api.Tag;

/**
 * ❌ A sketch sized from an example (error 1%: 200 counters a row, 16 KB) rather than from the data. Each counter is
 * shared by about 150 of the 30,000 videos, so every estimate carries a hundred or so other videos' views: enough to
 * reorder close neighbours (v-9 passes v-8) and to push v-11 in place of v-10.
 */
@Tag("known-broken")
class UndersizedSketchTest extends SketchContract {

    @Override
    double error() {
        return 0.01;
    }
}
