package com.engineeringwithspringboot.showcase.scalingreads.app.changes;

import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Copies;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.RedisGate;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.DatabaseTurns;
import com.engineeringwithspringboot.showcase.scalingreads.app.support.NotFound;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The one door for every change to something a product's page shows:
 * <ol>
 *   <li>One transaction: raise the version in the product's summary row, which locks it, so changes to one product
 *       happen one after the other; make the change; write the note. From the commit on it is true.</li>
 *   <li>Mark all copies in Redis with the new version. Not while this instance counts Redis as away: nothing is sent
 *       to a Redis that doesn't answer, where it would only pile up. The note is there for that.</li>
 *   <li>Delete the note.</li>
 * </ol>
 * If step 2 worked, every read that begins after this returns shows the change. If it didn't, the change is saved all
 * the same, and the {@link Sweeper} of any instance finishes the job within seconds.
 */
@Component
public class Changes {

    private static final Logger log = LoggerFactory.getLogger(Changes.class);

    private static final int LONGEST = 3;        // s, for the statements of a change together; each has its own 2 s

    /** @param marked every copy is marked; false: the change may take a few seconds to show everywhere */
    public record Saved<T>(T value, long version, boolean marked) {
    }

    private record Done<T>(T value, long version) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final DatabaseTurns database;
    private final Refreshes refreshes;
    private final Copies copies;

    Changes(JdbcClient jdbc, PlatformTransactionManager transactions, DatabaseTurns database, Refreshes refreshes,
            Copies copies) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setTimeout(LONGEST);
        this.database = database;
        this.refreshes = refreshes;
        this.copies = copies;
    }

    /** @param change runs inside the transaction, with the product's summary row locked */
    public <T> Saved<T> of(long product, Supplier<T> change) {
        var done = database.inRoom(() -> transaction.execute(status -> {
            var version = jdbc.sql("""
                    UPDATE product_summaries SET version = version + 1 WHERE product_id = :product RETURNING version""")
                    .param("product", product).query(Long.class).optional()
                    .orElseThrow(() -> new NotFound("no product " + product));
            var value = change.get();
            refreshes.note(new Refreshes.Note(product, version));
            return new Done<>(value, version);
        }));
        return new Saved<>(done.value(), done.version(), marked(new Refreshes.Note(product, done.version())));
    }

    private boolean marked(Refreshes.Note note) {
        try {
            copies.mark(note.product(), note.version());
        } catch (RedisGate.Away e) {
            return false;
        }
        try {
            refreshes.done(note);
        } catch (DataAccessException | TransactionException e) {
            log.warn("product {} is marked, but its note couldn't be deleted; the sweeper will", note.product());
        }
        return true;
    }
}
