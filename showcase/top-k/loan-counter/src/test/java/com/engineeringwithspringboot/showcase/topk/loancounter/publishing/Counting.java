package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.CopyPart;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Flush;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.FlushWriter;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Loan;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Step;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Writes loans to the shards with the service's own flushes, as if they had been read from Kafka. */
final class Counting {

    private final Shards shards;
    private final NetworkTime time;
    private final InstantSource clock;
    private final FlushWriter writer;
    private final int partitions;
    private final Map<Integer, Long> positions = new HashMap<>();

    Counting(Shards shards, NetworkTime time, InstantSource clock) {
        this.shards = shards;
        this.time = time;
        this.clock = clock;
        this.writer = new FlushWriter(time, clock);
        this.partitions = shards.all().stream().mapToInt(shard -> shard.partitions().size()).sum();
        for (int partition = 0; partition < partitions; partition++) {
            shards.of(partition).db().sql("INSERT INTO positions (partition, topic_id, next_offset) VALUES (?, 'T1', 0)").param(partition).update();
            positions.put(partition, 0L);
        }
    }

    static List<Loan> loans(String title, int number, String loanedAt, String receivedAt) {
        var loans = new ArrayList<Loan>();
        for (int i = 0; i < number; i++) {
            loans.add(new Loan(title, Instant.parse(loanedAt), Instant.parse(receivedAt)));
        }
        return loans;
    }

    /** Each on its title's shard, whose first partition moves on; then every partition is marked. */
    void count(List<Loan> loans, String mark) {
        for (var shard : shards.all()) {
            var here = loans.stream().filter(loan -> shard.holds(loan.titleId())).toList();
            if (!here.isEmpty()) {
                count(shard, shard.partitions().getFirst(), here, null);
            }
        }
        mark(mark);
    }

    void mark(String mark) {
        for (int partition = 0; partition < partitions; partition++) {
            count(shards.of(partition), partition, List.of(), Instant.parse(mark));
        }
    }

    /** One flush. Its mark is true once it is written. */
    void count(Shard shard, int partition, List<Loan> loans, Instant mark) {
        long from;
        synchronized (positions) {
            from = positions.get(partition);
        }
        long to = from + loans.size();
        var key = "desk-1:" + UUID.randomUUID() + ":f";
        var copies = new ArrayList<CopyPart>();
        if (!loans.isEmpty()) {
            var part = new CopyPart(partition, key, "a", clock.instant(), from);
            long offset = from;
            for (var loan : loans) {
                part.add(offset, loan, offset == from, time);
                offset++;
            }
            copies.add(part);
        }
        writer.write(shard, new Flush(List.of(new Step(partition, "T1", from, to, mark)), copies, List.of()));
        synchronized (positions) {
            positions.put(partition, to);
        }
    }

    /** Loans that could have been lent from here to there are missing on this partition. */
    void gap(int partition, String from, String to) {
        shards.of(partition).db().sql("""
                INSERT INTO gaps (partition, reason, from_offset, to_offset, loaned_from, loaned_to, noticed_at)
                VALUES (?, 'records-expired', 3, 9, ?, ?, ?)""")
                .params(partition, Sql.at(Instant.parse(from)), Sql.at(Instant.parse(to)), Sql.at(clock.instant())).update();
    }
}
