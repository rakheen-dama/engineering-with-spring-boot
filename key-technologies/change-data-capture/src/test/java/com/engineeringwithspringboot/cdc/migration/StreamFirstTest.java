package com.engineeringwithspringboot.cdc.migration;

class StreamFirstTest extends MigrationContract {

    @Override
    protected String strategy() {
        return "stream-first";
    }
}
