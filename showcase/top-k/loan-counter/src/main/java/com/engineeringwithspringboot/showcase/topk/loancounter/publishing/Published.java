package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions.Sum;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What the last record of a sheet said that Kafka has taken: a row in {@code published}, on shard 0. */
record Published(String key, long revision, long loans, long cameInLater, Status status, Instant sentAt) {

    /** Then it is sent again although it says the same: an instance that had lost its lock may have sent an older one since. */
    static final Duration AGAIN_AFTER = Duration.ofMinutes(10);

    static Map<String, Published> all(JdbcClient db) {
        var all = new HashMap<String, Published>();
        db.sql("SELECT key, revision, loans, came_in_later, status, sent_at FROM published").query(row -> {
            all.put(row.getString("key"), new Published(row.getString("key"), row.getLong("revision"), row.getLong("loans"),
                    row.getLong("came_in_later"), Status.valueOf(row.getString("status").toUpperCase(Locale.ROOT)), Sql.instant(row, "sent_at")));
        });
        return all;
    }

    /** Whether nobody needs that sheet again now. Counts only grow, so with the same total its list is the same, too. */
    boolean holds(Sum now, Status statusNow, Instant at) {
        return loans == now.loans() && cameInLater == now.cameInLater() && status == statusNow
                && at.isBefore(sentAt.plus(AGAIN_AFTER));
    }

    void note(JdbcClient db) {
        db.sql("""
                INSERT INTO published (key, revision, loans, came_in_later, status, sent_at) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (key) DO UPDATE SET revision = excluded.revision, loans = excluded.loans,
                    came_in_later = excluded.came_in_later, status = excluded.status, sent_at = excluded.sent_at""")
                .params(key, revision, loans, cameInLater, status.text(), Sql.at(sentAt)).update();
    }

    static void forget(JdbcClient db, Collection<String> keys) {
        if (!keys.isEmpty()) {
            db.sql("DELETE FROM published WHERE key = ANY(?::text[])").params((Object) keys.toArray(String[]::new)).update();
        }
    }
}
