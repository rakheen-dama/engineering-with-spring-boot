package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Writes down where reading goes on, if that isn't where it stopped, and in the same transaction what is missing. */
@Component
public class Starts {

    private static final Logger log = LoggerFactory.getLogger(Starts.class);
    private static final Duration AHEAD = Duration.ofMinutes(1);              // the furthest that a loan can be dated ahead

    private final InstantSource clock;
    private final Duration oldest;

    Starts(InstantSource clock, CounterProperties properties) {
        this.clock = clock;
        this.oldest = properties.oldest().plus(properties.clockAllowance());
    }

    /**
     * Answers where to go on.
     *
     * @param stored as it was read before Kafka was asked for {@code earliest} and {@code end}
     * @throws PositionMoved if it isn't that any more
     */
    public long goOn(Shard shard, int partition, Position stored, String topicId, long earliest, long end) {
        var start = Start.of(stored, topicId, earliest, end);
        if (stored == null || start.gap() != null) {
            shard.write(minute -> {
                move(shard, partition, stored, topicId, start.goOnAt());
                if (start.gap() != null) {
                    note(shard, partition, stored, start.gap());
                }
                return null;
            });
        }
        return start.goOnAt();
    }

    private static void move(Shard shard, int partition, Position stored, String topicId, long to) {
        int moved = stored == null
                ? shard.db().sql("INSERT INTO positions (partition, topic_id, next_offset) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
                        .params(partition, topicId, to).update()
                : shard.db().sql("UPDATE positions SET topic_id = ?, next_offset = ? WHERE partition = ? AND topic_id = ? AND next_offset = ?")
                        .params(topicId, to, partition, stored.topicId(), stored.nextOffset()).update();
        if (moved != 1) {
            throw new PositionMoved(partition, stored == null ? topicId : stored.topicId(), stored == null ? 0 : stored.nextOffset());
        }
    }

    private void note(Shard shard, int partition, Position stored, Start.Gap gap) {
        var now = clock.instant();
        var from = stored == null || stored.countedUpTo() == null ? Instant.EPOCH : stored.countedUpTo().minus(oldest);
        log.error("loans are missing on partition {}: {}, from offset {} to {}", partition, gap.reason(), gap.fromOffset(),
                gap.toOffset() == null ? "nobody knows where" : gap.toOffset());
        shard.db().sql("""
                INSERT INTO gaps (partition, reason, from_offset, to_offset, loaned_from, loaned_to, noticed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)""")
                .params(partition, gap.reason(), gap.fromOffset(), gap.toOffset(), Sql.at(from), Sql.at(now.plus(AHEAD)), Sql.at(now)).update();
    }
}
