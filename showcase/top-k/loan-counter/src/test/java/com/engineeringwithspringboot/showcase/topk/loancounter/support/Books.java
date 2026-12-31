package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** What stands in a shard's tables, read by plain SQL. */
public record Books(Shard shard) {

    public Map<String, Long> ever() {
        return loans("SELECT title_id, loans FROM loans_ever");
    }

    public Map<String, Long> lastHour() {
        return loans("SELECT title_id, loans FROM loans_last_hour");
    }

    public Map<String, Long> in(Kind kind, String start) {
        return loans("SELECT title_id, loans FROM " + kind.table() + " WHERE " + kind.text() + " = '" + start + "'");
    }

    private Map<String, Long> loans(String query) {
        var loans = new TreeMap<String, Long>();
        shard.db().sql(query).query(row -> {
            loans.put(row.getString(1), row.getLong(2));
        });
        return loans;
    }

    /** Of all rows with this kind: "start loans came_in_later". */
    public List<String> totals(Kind kind) {
        return shard.db().sql("SELECT start, loans, came_in_later FROM window_totals WHERE kind = ? ORDER BY start").param(kind.text())
                .query((row, n) -> Sql.instant(row, "start") + " " + row.getLong("loans") + " " + row.getLong("came_in_later")).list();
    }

    /** A single number. */
    public long number(String query) {
        return shard.db().sql(query).query(Long.class).single();
    }

    public long position(int partition) {
        return number("SELECT next_offset FROM positions WHERE partition = " + partition);
    }

    public Instant mark(int partition) {
        return shard.db().sql("SELECT counted_up_to FROM positions WHERE partition = ?").param(partition)
                .query((row, n) -> Sql.instant(row, "counted_up_to")).list().getFirst();
    }

    /** Every row of a table, as text, in the order of its columns. */
    public List<String> rows(String query) {
        return shard.db().sql("SELECT t::text FROM (" + query + ") t").query(String.class).list();
    }

    public void begin(int partition, long offset) {
        shard.db().sql("INSERT INTO positions (partition, topic_id, next_offset) VALUES (?, 'T1', ?)").params(partition, offset).update();
    }

    public void window(Instant minute) {
        shard.db().sql("UPDATE window_position SET minute = ?").param(Sql.at(minute)).update();
    }
}
