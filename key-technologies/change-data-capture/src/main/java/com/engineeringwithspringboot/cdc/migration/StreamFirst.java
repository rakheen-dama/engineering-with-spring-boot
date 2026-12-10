package com.engineeringwithspringboot.cdc.migration;

import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * ✅ Start capturing first, then backfill. Debezium creates the replication slot, which pins a WAL position,
 * and then reads the table in a snapshot taken at exactly that position (snapshot.mode=initial). Every write
 * is either in the snapshot (committed before the slot) or in the stream (committed after it), never neither.
 * The JDBC sink applies both; the application never knows a migration is running.
 */
@Component("stream-first")
class StreamFirst implements Migration {

    private static final AtomicInteger RUNS = new AtomicInteger();

    private final MigrationConnectors connectors;
    private final ObjectProvider<MigrationHook> hook;
    private MigrationConnectors.Run run;

    StreamFirst(MigrationConnectors connectors, ObjectProvider<MigrationHook> hook) {
        this.connectors = connectors;
        this.hook = hook;
    }

    @Override
    public void start() {
        run = new MigrationConnectors.Run("stream-first-" + RUNS.incrementAndGet());
        connectors.startSource(run, "initial");
        hook.ifAvailable(MigrationHook::whileStarting);   // the application keeps writing while the slot and snapshot start
        connectors.startSink(run);
        connectors.awaitRunning(run);
        // From the moment the slot exists, every later commit is in its stream; everything before is in the snapshot.
        connectors.await(() -> connectors.slotExists(run), "slot " + run.slot());
    }

    @Override
    public void reset() {
        if (run != null) connectors.tearDown(run);
        run = null;
    }
}
