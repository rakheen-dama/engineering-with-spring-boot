package com.engineeringwithspringboot.strava.leaderboard.board;

import com.engineeringwithspringboot.strava.leaderboard.LeaderboardProperties;
import com.engineeringwithspringboot.strava.leaderboard.LeaderboardProperties.Apply;
import jakarta.annotation.PostConstruct;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Episode 11b: if Redis lost the boards (it keeps nothing on disk here), computes all of them again from the efforts.
 * An advisory lock keeps events out meanwhile: {@link #sharedLock} is taken by every event's transaction, the
 * exclusive one by the rebuild, whichever instance runs it.
 */
@Component
public class Rebuild {

    private static final Logger log = LoggerFactory.getLogger(Rebuild.class);
    private static final String LOCK = "hashtext('leaderboard-rebuild')";

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final Boards boards;
    private final boolean possible;

    Rebuild(JdbcClient db, TransactionTemplate tx, Boards boards, LeaderboardProperties properties) {
        this.db = db;
        this.tx = tx;
        this.boards = boards;
        this.possible = properties.apply() == Apply.RECOMPUTE;
    }

    public static void sharedLock(JdbcClient db) {
        db.sql("SELECT pg_advisory_xact_lock_shared(" + LOCK + ")").query((rs, n) -> 0).single();
    }

    @PostConstruct
    @Scheduled(fixedDelayString = "${leaderboard.rebuild-check}")
    void ifLost() {
        if (!possible || boards.built()) {
            return;
        }
        try {
            rebuild();
        } catch (PessimisticLockingFailureException e) {
            log.info("leaderboards not rebuilt yet, events are still being applied: {}", e.toString());   // next check
        }
    }

    private void rebuild() {
        tx.executeWithoutResult(status -> {
            db.sql("SELECT pg_advisory_xact_lock(" + LOCK + ")").query((rs, n) -> 0).single();
            if (boards.built()) {
                return;                                      // another instance was first
            }
            long entries = totals() + days();
            boards.markBuilt();
            log.info("leaderboards rebuilt from the efforts: {} entries", entries);
        });
    }

    private long totals() {
        var rows = db.sql("""
                SELECT type, coalesce(country, 'world') AS region, athlete_id, sum(metres) AS metres FROM efforts
                WHERE counts GROUP BY GROUPING SETS ((type, country, athlete_id), (type, athlete_id))""")
                .query((rs, n) -> {
                    boards.set(boards.total(rs.getString(1), rs.getString(2)), rs.getString(3), rs.getLong(4));
                    return 1;
                }).list();
        return rows.size();
    }

    private long days() {
        var rows = db.sql("""
                SELECT type, coalesce(country, 'world') AS region, athlete_id, sum(metres) AS metres, day FROM efforts
                WHERE counts AND day > ?
                GROUP BY GROUPING SETS ((type, country, athlete_id, day), (type, athlete_id, day))""")
                .param(boards.today().minusDays(Boards.DAYS_KEPT))
                .query((rs, n) -> {
                    var day = rs.getObject(5, LocalDate.class);
                    var board = boards.day(rs.getString(1), rs.getString(2), day);
                    boards.set(board, rs.getString(3), rs.getLong(4));
                    boards.expire(board, day);
                    return 1;
                }).list();
        return rows.size();
    }
}
