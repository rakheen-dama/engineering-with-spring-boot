package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.LastHour;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.sql.SQLException;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Collection;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * Writes a flush: one transaction on its shard, always in the same order (contracts/counting.md, "The flush"): window position,
 * request keys, minutes and the last 60 of them, hour, day, month, ever and the totals, position and mark. All of it or nothing.
 */
@Component
public class FlushWriter {

    private static final Logger log = LoggerFactory.getLogger(FlushWriter.class);

    private final NetworkTime time;
    private final InstantSource clock;

    public FlushWriter(NetworkTime time, InstantSource clock) {
        this.time = time;
        this.clock = clock;
    }

    private record Tally(long loans, long repeats, long rows) {

        static final Tally NOTHING = new Tally(0, 0, 0);

        Tally plus(Tally other) {
            return new Tally(loans + other.loans, repeats + other.repeats, rows + other.rows);
        }
    }

    /**
     * @throws PositionMoved         if a partition isn't where the flush began; nothing is written, as with every other failure
     * @throws IllegalStateException if it brings loans that don't lie between its own positions
     */
    public void write(Shard shard, Flush flush) {
        flush.copies().forEach(copy -> belongs(flush, copy.partition(), copy.firstOffset(), copy.lastOffset()));
        flush.unreadable().forEach(record -> belongs(flush, record.partition(), record.offset(), record.offset()));
        try {
            shard.write(minute -> {
                finish(shard, flush, count(shard, flush.copies(), new LastHour(minute)));
                return null;
            });
        } catch (DataAccessException e) {
            if (!isAboutTheContent(e)) {
                throw e;
            }
            shard.write(minute -> {
                finish(shard, flush, countOneByOne(shard, flush.copies(), new LastHour(minute)));
                return null;
            });
        }
    }

    /** Loans from elsewhere were counted before, or will be again: whoever put the flush together has lost count. */
    private static void belongs(Flush flush, int partition, long first, long last) {
        if (flush.steps().stream().noneMatch(step -> step.partition() == partition && step.from() <= first && last < step.to())) {
            throw new IllegalStateException("offsets " + first + " to " + last + " of partition " + partition + " aren't between the flush's positions");
        }
    }

    private Tally count(Shard shard, Collection<CopyPart> copies, LastHour window) {
        if (copies.isEmpty()) {
            return Tally.NOTHING;
        }
        var claims = RequestKeys.claim(shard.db(), copies);
        var counted = copies.stream().filter(copy -> copy.copy().equals(claims.counting().get(copy.requestKey()))).toList();
        long repeats = copies.stream().filter(CopyPart::first).count() - counted.stream().filter(CopyPart::first).count();
        var sums = new Sums(counted, window, time);
        return new Tally(sums.loans(), repeats, claims.rows() + sums.write(shard.db()));
    }

    /** After a refusal: each copy behind a savepoint, so that the one with the bad loan can be left out. */
    private Tally countOneByOne(Shard shard, Collection<CopyPart> copies, LastHour window) {
        var tally = Tally.NOTHING;
        for (var copy : copies) {
            shard.db().sql("SAVEPOINT copy").update();
            try {
                tally = tally.plus(count(shard, List.of(copy), window));
                shard.db().sql("RELEASE SAVEPOINT copy").update();
            } catch (DataAccessException e) {
                if (!isAboutTheContent(e)) {
                    throw e;
                }
                shard.db().sql("ROLLBACK TO SAVEPOINT copy").update();
                setAside(shard, copy);
            }
        }
        return tally;
    }

    /** SQLSTATE class 22 or 23: a value or a constraint, which will be the same the next time. */
    private static boolean isAboutTheContent(DataAccessException e) {
        return e.getRootCause() instanceof SQLException cause && cause.getSQLState() != null
                && (cause.getSQLState().startsWith("22") || cause.getSQLState().startsWith("23"));
    }

    private void setAside(Shard shard, CopyPart copy) {
        log.warn("{} refuses {} loans at offsets {} to {} of partition {}: they are set aside", shard, copy.loans(), copy.firstOffset(),
                copy.lastOffset(), copy.partition());
        setAside(shard, copy.partition(), copy.firstOffset(), copy.lastOffset(), copy.requestKey(), copy.copy(), copy.loans(),
                "refused-by-database", new Missing(copy.earliest(), copy.latest().plusMillis(1)));
    }

    private void setAside(Shard shard, Unreadable record) {
        setAside(shard, record.partition(), record.offset(), record.offset(), record.requestKey(), record.copy(), 1, "unreadable",
                new Missing(record.loanedFrom(), record.loanedTo()));
    }

    private void setAside(Shard shard, int partition, long first, long last, String key, String copy, long loans, String reason,
                          Missing span) {
        shard.db().sql("""
                INSERT INTO set_aside (partition, first_offset, last_offset, request_key, copy, loans, reason, loaned_from, loaned_to,
                    set_aside_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(partition, first, last, key, copy, loans, reason, storable(span.loanedFrom()), storable(span.loanedTo()),
                        Sql.at(clock.instant())).update();
    }

    /** The date may be the very thing that Postgres refuses. */
    private static Object storable(Instant at) {
        return Sql.at(at.isBefore(Instant.EPOCH) ? Instant.EPOCH : at);
    }

    private void finish(Shard shard, Flush flush, Tally tally) {
        if (!flush.unreadable().isEmpty()) {
            var first = flush.unreadable().iterator().next();
            log.warn("{} records can't be read, the first at offset {} of partition {}: they are set aside", flush.unreadable().size(),
                    first.offset(), first.partition());
            flush.unreadable().forEach(record -> setAside(shard, record));
        }
        for (var step : flush.steps()) {
            int moved = shard.db().sql("""
                    UPDATE positions SET next_offset = :to, counted_up_to = greatest(counted_up_to, :mark::timestamptz)
                    WHERE partition = :partition AND topic_id = :topic AND next_offset = :from""")
                    .param("to", step.to()).param("mark", Sql.at(step.mark())).param("partition", step.partition())
                    .param("topic", step.topicId()).param("from", step.from()).update();
            if (moved != 1) {
                throw new PositionMoved(step.partition(), step.topicId(), step.from());
            }
        }
        if (!tally.equals(Tally.NOTHING)) {
            shard.db().sql("UPDATE tallies SET loans = loans + ?, repeats = repeats + ?, row_updates = row_updates + ?")
                    .params(tally.loans(), tally.repeats(), tally.rows()).update();
        }
    }
}
