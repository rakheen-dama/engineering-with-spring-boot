package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.LastHour;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Moves the last 60 minutes on, inside {@link com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard#write}. Before and
 * after it, {@code loans_last_hour} is the sum of the minute rows that are in the window.
 */
final class LastHourMove {

    /** What comes in less what leaves: rows of as many minutes as the window moves, twice, and not of sixty. */
    static final String CHANGES = """
            SELECT title_id, sum(loans)::bigint AS loans FROM (
                SELECT title_id, loans FROM loans_by_minute WHERE minute >= ? AND minute < ?
                UNION ALL
                SELECT title_id, -loans FROM loans_by_minute WHERE minute >= ? AND minute < ?) AS moved
            GROUP BY title_id
            """;

    private LastHourMove() {
    }

    /** @return false if the window is further on already: it never goes back, and nothing was done */
    static boolean to(JdbcClient db, Instant from, Instant to) {
        if (to.isBefore(from)) {
            return false;
        }
        if (to.equals(from)) {
            return true;
        }
        var before = new LastHour(from);
        var after = new LastHour(to);
        if (after.start().isBefore(before.end())) {
            db.sql("INSERT INTO loans_last_hour (title_id, loans) " + CHANGES
                    + "ON CONFLICT (title_id) DO UPDATE SET loans = loans_last_hour.loans + excluded.loans")
                    .params(Sql.at(before.end()), Sql.at(after.end()), Sql.at(before.start()), Sql.at(after.start())).update();
            db.sql("DELETE FROM loans_last_hour WHERE loans = 0").update();
        } else {
            db.sql("DELETE FROM loans_last_hour").update();
            db.sql("""
                    INSERT INTO loans_last_hour (title_id, loans)
                    SELECT title_id, sum(loans) FROM loans_by_minute WHERE minute >= ? AND minute < ? GROUP BY title_id""")
                    .params(Sql.at(after.start()), Sql.at(after.end())).update();
        }
        db.sql("UPDATE window_position SET minute = ?").param(Sql.at(to)).update();
        return true;
    }
}
