package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Position;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.common.utils.Utils;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Looks at every shard again and again while loans come in, mark and counts in one snapshot, and holds against it what the desks
 * had their 202 for: whatever was answered before the mark must be there, wholly, and nothing may be there twice.
 */
public final class Watch implements AutoCloseable {

    private record Look(int shard, Instant mark, Map<String, Long> ever) {
    }

    private final Counter counter;
    private final List<Look> looks = java.util.Collections.synchronizedList(new ArrayList<>());
    private final Thread thread;
    private volatile boolean ended;

    public Watch(Counter counter) {
        this.counter = counter;
        thread = Thread.ofPlatform().name("watch").start(this::look);
    }

    private void look() {
        while (!ended) {
            for (int shard = 0; shard < counter.urls.size(); shard++) {
                try {
                    looks.add(look(shard));
                } catch (RuntimeException e) {
                    // the shard is away, which is what some tests are about
                }
            }
            try {
                TimeUnit.MILLISECONDS.sleep(150);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private Look look(int shard) {
        var connections = new DriverManagerDataSource(counter.urls.get(shard), "counter", Postgres.PASSWORD);
        var snapshot = new TransactionTemplate(new JdbcTransactionManager(connections));
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var db = JdbcClient.create(connections);
        return snapshot.execute(status -> {
            var marks = Position.all(db);
            var ever = new HashMap<String, Long>();
            db.sql("SELECT title_id, loans FROM loans_ever WHERE title_id LIKE 'once-%'").query(row -> {
                ever.put(row.getString(1), row.getLong(2));
            });
            return new Look(shard, marks.isEmpty() ? null : marks.getFirst().countedUpTo(), ever);
        });
    }

    /** Everything that was wrong in any look. Also fails if there was next to nothing to see. */
    public List<String> wrongs(Desks desks) {
        ended = true;
        try {
            thread.join(20_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        var once = new ArrayList<Map<String, Instant>>();
        counter.urls.forEach(url -> once.add(new HashMap<>()));
        desks.accepted().forEach(request -> request.titles.stream().filter(title -> title.startsWith("once-"))
                .forEach(title -> once.get(partition(title)).put(title, request.acceptedAt())));
        var wrongs = new ArrayList<String>();
        var marks = new HashMap<Integer, Instant>();
        int marked = 0;
        for (var look : List.copyOf(looks)) {
            look.ever().forEach((title, loans) -> {
                if (loans != 1) {
                    wrongs.add(title + " counts " + loans);
                }
            });
            if (look.mark() == null) {
                continue;
            }
            var before = marks.put(look.shard(), look.mark());
            if (before != null && before.isAfter(look.mark())) {
                wrongs.add("the mark of shard " + look.shard() + " went back from " + before + " to " + look.mark());
            }
            marked += look.mark().equals(before) ? 0 : 1;
            once.get(look.shard()).forEach((title, acceptedAt) -> {
                if (acceptedAt.isBefore(look.mark()) && !look.ever().containsKey(title)) {
                    wrongs.add("mark " + look.mark() + " on shard " + look.shard() + ", but not there: " + title + ", answered " + acceptedAt);
                }
            });
        }
        if (marked < 10) {
            wrongs.add("only " + marked + " marks were seen");
        }
        System.out.printf("watch: %d looks, %d marks, %d requests%n", looks.size(), marked, desks.accepted().size());
        return wrongs.stream().limit(20).toList();
    }

    private static int partition(String title) {
        return Utils.toPositive(Utils.murmur2(title.getBytes(java.nio.charset.StandardCharsets.UTF_8))) % 4;
    }

    @Override
    public void close() {
        ended = true;
    }
}
