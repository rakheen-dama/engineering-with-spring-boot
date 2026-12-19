package com.engineeringwithspringboot.strava.leaderboard.read;

import com.engineeringwithspringboot.strava.leaderboard.board.Boards;
import com.engineeringwithspringboot.strava.leaderboard.board.Entry;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Episode 11's ❌ option: add up everybody's activities for every reader. Always right, and always all of them. */
public class QueryTotals implements Totals {

    private final JdbcClient db;

    public QueryTotals(JdbcClient db) {
        this.db = db;
    }

    @Override
    public List<Entry> top(String type, String region, int k) {
        return db.sql("""
                SELECT athlete_id, sum(metres) AS metres FROM efforts
                WHERE counts AND type = ? AND (? OR country = ?)
                GROUP BY athlete_id ORDER BY metres DESC, athlete_id COLLATE "C" DESC LIMIT ?""")
                .params(type, region.equals(Boards.WORLD), region, k).query(Entry.class).list();
    }
}
