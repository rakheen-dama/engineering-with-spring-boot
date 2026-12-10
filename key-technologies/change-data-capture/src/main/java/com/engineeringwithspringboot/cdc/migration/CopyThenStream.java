package com.engineeringwithspringboot.cdc.migration;

import com.engineeringwithspringboot.cdc.Target;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * ❌ Copy the table first, then start streaming changes "from now". Between the copy's read and the moment the
 * replication slot exists, writes keep landing in the old database, and neither half sees them: the copy read
 * too early, the stream starts too late. The new database silently differs.
 */
@Component("copy-then-stream")
class CopyThenStream implements Migration {

    record Product(long id, String name, BigDecimal price, long version, OffsetDateTime updatedAt) {
    }

    private final MigrationConnectors connectors;
    private final JdbcClient source;
    private final Target target;
    private final ObjectProvider<MigrationHook> hook;
    private MigrationConnectors.Run run;

    CopyThenStream(MigrationConnectors connectors, JdbcClient source, Target target, ObjectProvider<MigrationHook> hook) {
        this.connectors = connectors;
        this.source = source;
        this.target = target;
        this.hook = hook;
    }

    @Override
    public synchronized void start() {
        if (run != null) throw new IllegalStateException("a copy-then-stream migration is already running; reset it first");
        run = MigrationConnectors.Run.next("copy-then-stream");
        // 1. Backfill: copy every row as it is right now.
        for (var p : source.sql("SELECT id, name, price, version, updated_at FROM products").query(Product.class).list()) {
            target.shopV2().sql("""
                            INSERT INTO products (id, name, price, version, updated_at)
                            VALUES (:id, :name, :price, :version, :updatedAt)
                            """)
                    .paramSource(p).update();
        }
        hook.ifAvailable(MigrationHook::whileStarting);   // the application keeps writing meanwhile
        // 2. Then stream changes from here on (no snapshot: we already copied).
        connectors.startSource(run, "no_data");
        connectors.startSink(run);
        connectors.awaitRunning(run);
        connectors.await(() -> connectors.streaming(run), "slot " + run.slot() + " to stream");
    }

    @Override
    public synchronized void reset() {
        if (run != null) connectors.tearDown(run);
        run = null;
    }
}
