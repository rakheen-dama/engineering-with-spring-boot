package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.LastHour;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Once a minute, what no window needs any more leaves (contracts/counting.md, "Clearing up"). */
@Component
public class ClearingUp {

    static final int KEYS_AT_ONCE = 10_000;

    private static final Logger log = LoggerFactory.getLogger(ClearingUp.class);

    private final Shards shards;
    private final CounterProperties properties;

    ClearingUp(Shards shards, CounterProperties properties) {
        this.shards = shards;
        this.properties = properties;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 60_000)
    void run() {
        for (int partition = 0; partition < properties.database().urls().size(); partition++) {
            try {
                clear(shards.of(partition));
            } catch (RuntimeException e) {                    // the next minute; whoever counts or publishes says that it's away
                log.debug("nothing is cleared up", e);
            }
        }
    }

    void clear(Shard shard) {
        shard.write(minute -> {
            var minutes = new LastHour(minute).start().minus(properties.keepMinutes());
            var hours = minute.minus(properties.keepHours());
            drop(shard, Kind.MINUTE, minutes);
            drop(shard, Kind.HOUR, hours);
            return null;
        });
        while (forgetKeys(shard) == KEYS_AT_ONCE) {           // a transaction for each lot, so that counting isn't held up
            Thread.yield();
        }
    }

    /** Whole chunks; the totals, which have none, row by row. */
    private static void drop(Shard shard, Kind kind, Instant before) {
        shard.db().sql("SELECT count(*) FROM drop_chunks(?::regclass, older_than => ?)").params(kind.table(), Sql.at(before))
                .query(Long.class).single();
        shard.db().sql("DELETE FROM window_totals WHERE kind = ? AND start < ?").params(kind.text(), Sql.at(before)).update();
    }

    /**
     * Gap 7. By the oldest mark of the shard's partitions, not by the clock: while counting is behind, another copy of an old
     * request may still be waiting in Kafka. Without a mark of every partition nothing goes.
     */
    private int forgetKeys(Shard shard) {
        return shard.write(minute -> {
            var marks = Position.all(shard.db()).stream().map(Position::countedUpTo).toList();
            if (marks.contains(null) || marks.size() < shard.partitions().size()) {
                return 0;
            }
            var oldest = marks.stream().min(Instant::compareTo).orElseThrow();
            return RequestKeys.forget(shard.db(), oldest.minus(properties.keepKeys()), KEYS_AT_ONCE);
        });
    }
}
