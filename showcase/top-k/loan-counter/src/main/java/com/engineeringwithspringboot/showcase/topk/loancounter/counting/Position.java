package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * How far a partition is counted, as its shard has it.
 *
 * @param nextOffset  the next one to read
 * @param countedUpTo the mark: every loan answered with 202 before it is in the counts beside it. Null: there is none yet
 */
public record Position(int partition, String topicId, long nextOffset, Instant countedUpTo) {

    /** This shard's, in order of partition. One that nobody has begun to read isn't there. */
    public static List<Position> all(JdbcClient db) {
        return db.sql("SELECT partition, topic_id, next_offset, counted_up_to FROM positions ORDER BY partition")
                .query((row, n) -> new Position(row.getInt("partition"), row.getString("topic_id"), row.getLong("next_offset"),
                        Sql.instant(row, "counted_up_to"))).list();
    }
}
