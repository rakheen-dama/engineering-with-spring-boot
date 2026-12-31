package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Which copy of each request counts on this shard: the first one that was seen. On every partition a copy's loans come before
 * those of the next copy, and all of them hold the same loans, so it doesn't matter which it is as long as it stays that one.
 */
final class RequestKeys {

    private RequestKeys() {
    }

    /** @param counting the copy that counts, by key; {@code rows}: how many keys were new */
    record Claims(Map<String, String> counting, int rows) {
    }

    /** Claims every key that is free for the first of these copies that has it. */
    static Claims claim(JdbcClient db, Collection<CopyPart> copies) {
        var firsts = new LinkedHashMap<String, CopyPart>();
        copies.forEach(copy -> firsts.putIfAbsent(copy.requestKey(), copy));
        var keys = firsts.keySet().toArray(String[]::new);
        int rows = db.sql("""
                INSERT INTO request_keys (request_key, copy, received_at)
                SELECT * FROM unnest(?::text[], ?::text[], ?::timestamptz[]) ON CONFLICT (request_key) DO NOTHING""")
                .params(keys, firsts.values().stream().map(CopyPart::copy).toArray(String[]::new),
                        firsts.values().stream().map(copy -> copy.receivedAt().toString()).toArray(String[]::new)).update();
        var counting = new HashMap<String, String>();
        db.sql("SELECT request_key, copy FROM request_keys WHERE request_key = ANY(?::text[])").param(keys).query(row -> {
            counting.put(row.getString(1), row.getString(2));
        });
        return new Claims(counting, rows);
    }

    /** Forgets some of those handed in at this moment or before; answers how many. */
    static int forget(JdbcClient db, Instant until, int atMost) {
        return db.sql("""
                DELETE FROM request_keys WHERE request_key IN (
                    SELECT request_key FROM request_keys WHERE received_at <= ? ORDER BY received_at LIMIT ?)""")
                .params(Sql.at(until), atMost).update();
    }
}
