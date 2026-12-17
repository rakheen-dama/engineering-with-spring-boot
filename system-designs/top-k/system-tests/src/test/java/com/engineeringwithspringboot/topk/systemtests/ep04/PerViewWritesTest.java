package com.engineeringwithspringboot.topk.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/** ❌ A transaction and a row update per view: 10,000 rows for 10,000 views. */
@Tag("known-broken")
class PerViewWritesTest extends WriteCostContract {

    @Override
    String ingest() {
        return "per-view";
    }
}
