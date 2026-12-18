package com.engineeringwithspringboot.showcase.scalingreads.app.changes;

import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Copies;
import java.time.Duration;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The notes "the cached page of this product is older than version 8" ({@code pending_refreshes}). Postgres and Redis
 * have no transaction in common: an app that dies between the two, or a Redis that is away just then, would leave the
 * old page in the cache until it expires. So the note is part of the change itself, and whoever marks the copies
 * deletes it. One that is left over is applied by any instance ({@link Sweeper}).
 */
@Component
class Refreshes {

    private static final int BATCH = 100;

    record Note(long product, long version) {
    }

    private final JdbcClient jdbc;
    private final Copies copies;

    Refreshes(JdbcClient jdbc, Copies copies) {
        this.jdbc = jdbc;
        this.copies = copies;
    }

    /** Part of the change's transaction. Keeps the time of the oldest open change: it is that one that waits. */
    void note(Note note) {
        jdbc.sql("""
                INSERT INTO pending_refreshes (product_id, version) VALUES (:product, :version)
                ON CONFLICT (product_id) DO UPDATE SET version = EXCLUDED.version""")
                .param("product", note.product()).param("version", note.version()).update();
    }

    /** Deletes the note once it is done, unless a later change has written a newer one over it. */
    void done(Note note) {
        jdbc.sql("DELETE FROM pending_refreshes WHERE product_id = :product AND version <= :version")
                .param("product", note.product()).param("version", note.version()).update();
    }

    /** Marks the copies of every product that has a note at least this old. Returns how many there were. */
    int applyOlderThan(Duration age) {
        int applied = 0;
        long after = 0;
        while (true) {
            var notes = open(age, after);
            for (var note : notes) {
                copies.mark(note.product(), note.version());
                done(note);
            }
            applied += notes.size();
            if (notes.size() < BATCH) {
                return applied;
            }
            after = notes.getLast().product();
        }
    }

    private List<Note> open(Duration age, long after) {
        return jdbc.sql("""
                SELECT product_id AS product, version FROM pending_refreshes
                WHERE product_id > :after AND noted_at <= clock_timestamp() - :age * interval '1 ms'
                ORDER BY product_id LIMIT :batch""")
                .param("after", after).param("age", age.toMillis()).param("batch", BATCH).query(Note.class).list();
    }
}
