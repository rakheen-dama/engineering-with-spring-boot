package com.engineeringwithspringboot.youtube.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/** ❌ Every report is a Postgres upsert: 6,000 row writes for 6,000 reports, almost all overwritten within seconds. */
@Tag("known-broken")
class PerReportTest extends ProgressStoreContract {

    @Override
    protected String store() {
        return "per-report";
    }
}
