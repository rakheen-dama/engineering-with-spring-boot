package com.engineeringwithspringboot.topk.counter.store;

import com.engineeringwithspringboot.topk.counter.consume.Deltas;
import com.engineeringwithspringboot.topk.counter.consume.Flush;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 11: count each request once on this shard. In the flush's transaction, each request key in the flush is
 * claimed for the first copy of it seen (the earliest: a resend comes after the attempt it repeats, and a request is
 * one Kafka transaction, so on every partition its records come before the resend's). Views of the claimed copy
 * count, including those of a copy that spans two flushes; views of any other copy are skipped. One row written per
 * request, not per view.
 */
final class RequestKeys {

    private RequestKeys() {
    }

    /** The views of {@code flush} to count. */
    static Deltas counted(JdbcClient db, Flush flush) {
        var firstCopy = new LinkedHashMap<String, String>();
        flush.byCopy().keySet().forEach(copy -> {
            if (copy.requestKey() != null) {
                firstCopy.putIfAbsent(copy.requestKey(), copy.copyId());
            }
        });
        var claimed = new HashMap<String, String>();
        if (!firstCopy.isEmpty()) {
            var keys = firstCopy.keySet().toArray(String[]::new);
            db.sql("""
                    INSERT INTO counted_requests (request_key, copy_id)
                    SELECT * FROM unnest(?::text[], ?::text[]) ON CONFLICT (request_key) DO NOTHING""")
                    .params(keys, firstCopy.values().toArray(String[]::new)).update();
            db.sql("SELECT request_key, copy_id FROM counted_requests WHERE request_key = ANY(?::text[])")
                    .params((Object) keys).query(rs -> {
                        claimed.put(rs.getString(1), rs.getString(2));
                    });
        }
        var counted = new Deltas();
        flush.byCopy().forEach((copy, deltas) -> {
            if (copy.requestKey() == null || copy.copyId().equals(claimed.get(copy.requestKey()))) {
                counted.addAll(deltas);
            }
        });
        return counted;
    }

    /** Forgets requests counted longer ago than a player may still resend them. */
    static void forget(JdbcClient db, Duration window) {
        db.sql("DELETE FROM counted_requests WHERE counted_at < now() - make_interval(secs => ?)")
                .params((double) window.toSeconds()).update();
    }
}
