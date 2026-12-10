package com.engineeringwithspringboot.cdc.migration;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class CopyThenStreamTest extends MigrationContract {

    @Override
    protected String strategy() {
        return "copy-then-stream";
    }
}
