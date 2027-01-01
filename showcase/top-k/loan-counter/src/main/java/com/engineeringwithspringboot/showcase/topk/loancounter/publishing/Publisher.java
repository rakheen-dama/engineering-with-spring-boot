package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.reading.LoansTopic;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.InstantSource;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Publishes the boards, the sheets that changed, the list of sheets and the operator's figures (contracts/counting.md,
 * "Publishing"). All shards or nothing: a list without one of them would be wrong. Used by one thread.
 */
@Component
class Publisher {

    /** Kafka hasn't taken all of a publication. What it took is noted; the rest is in the next one. */
    static final class NotAllTaken extends RuntimeException {
        NotAllTaken(Exception cause) {
            super(cause);
        }
    }

    /** Everything answers, but nothing true can be published yet. */
    static final class NotNow extends RuntimeException {
        NotNow(String why) {
            super(why);
        }
    }

    private final Shards shards;
    private final ShardReader reader;
    private final Sheets sheets;
    private final LoansTopic loans;
    private final Snapshots snapshots;
    private final NetworkTime time;
    private final InstantSource clock;
    private final int keep;
    private final Facts facts;
    private History history = new History();

    Publisher(Shards shards, ShardReader reader, Sheets sheets, LoansTopic loans, Snapshots snapshots, NetworkTime time, InstantSource clock,
              CounterProperties properties) {
        this.shards = shards;
        this.reader = reader;
        this.sheets = sheets;
        this.loans = loans;
        this.snapshots = snapshots;
        this.time = time;
        this.clock = clock;
        this.keep = properties.keep();
        this.facts = new Facts(time.zone());
    }

    /**
     * One publication. Throws if a shard or Kafka doesn't answer: then nothing was sent, or not all of it.
     *
     * @return false if another instance is at it
     * @throws NotNow if a window is further on already, or a partition has no mark yet
     */
    boolean publish() {
        var all = shards.all();
        var first = all.getFirst();
        // The lock is held to the end: a round that begins before this one is sent is somebody else's.
        var answer = first.transaction(() -> isOurs(first.db()) ? round(all, first.db()) : null);
        if (answer == null) {
            return false;
        }
        if (answer.problem() != null) {
            throw new NotAllTaken(answer.problem());
        }
        return true;
    }

    /** What this instance remembers of its publications, and its producer: the next one begins as after a start. */
    void forget() {
        history = new History();
        snapshots.forget();
    }

    private static boolean isOurs(JdbcClient db) {
        return db.sql("SELECT pg_try_advisory_xact_lock(hashtext('snapshots'))").query(Boolean.class).single();
    }

    /** @param db the connection to shard 0 that holds the lock */
    private Snapshots.Answer round(List<Shard> all, JdbcClient db) {
        long revision = db.sql("SELECT nextval('snapshot_revision')").query(Long.class).single();
        history.drew(revision);
        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        var listed = sheets.listed(now);

        var boards = new ArrayList<ShardReader.Boards>();
        var unmarked = new ArrayList<Integer>();
        for (var shard : all) {
            var read = reader.boards(shard, now, listed);
            if (read.isEmpty()) {
                throw new NotNow("the last 60 minutes of " + shard + " are further on than this clock, " + now);
            }
            unmarked.addAll(read.get().progress().unmarked(shard));
            boards.add(read.get());
        }
        if (!unmarked.isEmpty()) {
            throw noMark(unmarked);
        }
        var ends = Ends.of(loans, all.stream().flatMap(shard -> shard.partitions().stream()).toList());
        var publication = new Publication(revision, now, time, sheets, keep, boards, ends, history);

        // Read here, on the lock's own connection: an instance that was frozen and has lost the lock gets no further.
        var published = Published.all(db);
        var changed = listed.stream().filter(sheet -> !publication.isUpToDate(sheet, published.get(sheet.key()))).toList();
        var parts = new ArrayList<ShardReader.SheetParts>();
        if (!changed.isEmpty()) {
            for (var shard : all) {
                var read = reader.sheets(shard, changed);
                if (!read.progress().unmarked(shard).isEmpty()) {
                    throw noMark(read.progress().unmarked(shard));
                }
                parts.add(read);
            }
        }

        var messages = new ArrayList<Snapshots.Message>();
        var fresh = new LinkedHashMap<String, Published>();
        for (var span : changed) {
            var sheet = publication.sheet(span, parts);
            fresh.put(span.key(), publication.asPublished(sheet, span));
            messages.add(new Snapshots.Message(span.key(), sheet));
        }
        for (var window : Window.values()) {
            messages.add(new Snapshots.Message(window.key(), publication.board(window, facts, history)));
        }
        messages.add(new Snapshots.Message("sheets", publication.list(listed, together(published, fresh))));
        messages.add(new Snapshots.Message("counting", publication.counting(history)));
        var left = published.keySet().stream().filter(key -> listed.stream().noneMatch(sheet -> sheet.key().equals(key))).toList();
        left.forEach(key -> messages.add(new Snapshots.Message(key, null)));

        var answer = snapshots.send(revision, messages);
        fresh.values().stream().filter(sheet -> answer.taken().contains(sheet.key())).forEach(sheet -> sheet.note(db));
        Published.forget(db, left.stream().filter(answer.taken()::contains).toList());
        if (answer.problem() == null) {
            history.published(now, boards.stream().map(ShardReader.Boards::tally).toList());
        }
        return answer;
    }

    private static NotNow noMark(List<Integer> partitions) {
        return new NotNow("nobody can say yet how far partitions " + partitions + " are counted");
    }

    private static Map<String, Published> together(Map<String, Published> before, Map<String, Published> now) {
        var all = new HashMap<>(before);
        all.putAll(now);
        return all;
    }
}
