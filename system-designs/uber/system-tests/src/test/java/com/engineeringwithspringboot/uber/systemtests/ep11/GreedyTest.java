package com.engineeringwithspringboot.uber.systemtests.ep11;

import org.junit.jupiter.api.Tag;

/** ❌ Whoever asks first gets their nearest driver, whatever that does to the next one. */
@Tag("known-broken")
class GreedyTest extends BatchContract {

    @Override
    String assignment() {
        return "greedy";
    }
}
