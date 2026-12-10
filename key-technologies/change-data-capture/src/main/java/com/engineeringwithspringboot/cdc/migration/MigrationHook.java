package com.engineeringwithspringboot.cdc.migration;

/**
 * Test-only seam: called at the moment a migration is most exposed to concurrent writes. copy-then-stream calls
 * it between its backfill and starting the stream; stream-first right after registering the source connector,
 * while Debezium creates the slot and snapshots the table. The test writes to the old database here.
 */
public interface MigrationHook {

    void whileStarting();
}
