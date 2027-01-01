package com.engineeringwithspringboot.showcase.topk.loancounter.shards;

import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.InstantSource;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.apache.kafka.common.utils.Utils;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** One of the databases: every loan of the titles whose partition is counted here. */
public final class Shard {

    private final int index;
    private final int shards;
    private final int partitions;
    private final NetworkTime time;
    private final InstantSource clock;
    private final JdbcClient db;
    private final TransactionTemplate transaction;

    Shard(int index, int shards, int partitions, NetworkTime time, InstantSource clock, DataSource connections) {
        this.index = index;
        this.shards = shards;
        this.partitions = partitions;
        this.time = time;
        this.clock = clock;
        this.db = JdbcClient.create(connections);
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(connections));
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public int index() {
        return index;
    }

    /** Within {@link #write} and {@link #transaction}: that transaction's connection. */
    public JdbcClient db() {
        return db;
    }

    /**
     * <b>Every transaction that writes to a shard's counts is one of these.</b> It begins by locking the window position, so
     * writers come one after the other, and gives the work the minute that the last 60 minutes stand at. Always a transaction of
     * its own, also inside another one.
     */
    public <T> T write(Function<Instant, T> work) {
        return transaction.execute(status -> work.apply(lockedMinute()));
    }

    /** A transaction that doesn't lock the window position: for the publisher's lock on shard 0, and for reading. */
    public <T> T transaction(Supplier<T> work) {
        return transaction.execute(status -> work.get());
    }

    private Instant lockedMinute() {
        var stored = db.sql("SELECT minute FROM window_position FOR UPDATE")
                .query((row, n) -> row.getObject("minute", OffsetDateTime.class)).list().getFirst();
        if (stored != null) {
            return stored.toInstant();
        }
        var now = time.start(Kind.MINUTE, clock.instant());
        db.sql("UPDATE window_position SET minute = ?").param(Sql.at(now)).update();
        return now;
    }

    /** The partitions of {@code loans} that are counted here. */
    public List<Integer> partitions() {
        return IntStream.range(0, partitions).filter(partition -> partition % shards == index).boxed().toList();
    }

    /** Whether this title's loans are counted here: its partition is what Kafka's producer makes of its key. */
    public boolean holds(String titleId) {
        int partition = Utils.toPositive(Utils.murmur2(titleId.getBytes(StandardCharsets.UTF_8))) % partitions;
        return partition % shards == index;
    }

    @Override
    public String toString() {
        return "shard " + index;
    }
}
