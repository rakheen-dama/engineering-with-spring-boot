package com.engineeringwithspringboot.showcase.strava.leaderboard.boards;

import com.engineeringwithspringboot.showcase.strava.leaderboard.efforts.Efforts;
import com.engineeringwithspringboot.showcase.strava.leaderboard.efforts.Locks;
import com.engineeringwithspringboot.showcase.strava.leaderboard.redis.Redis;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.strava.leaderboard.support.DatabaseLog;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedRuntimeException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Computes every board again from the efforts if Redis lost them. A lock that every event takes shared keeps events out
 * meanwhile, and other instances. If Redis loses its memory while this goes on, the token is gone and nothing is marked
 * whole: the next look starts again.
 */
@Component
class Rebuild {

    private static final Logger log = LoggerFactory.getLogger(Rebuild.class);

    private final TransactionTemplate tx;
    private final Locks locks;
    private final Efforts efforts;
    private final BoardWriter boards;
    private final DatabaseLog database;

    Rebuild(TransactionTemplate tx, Locks locks, Efforts efforts, BoardWriter boards, DatabaseLog database) {
        this.tx = tx;
        this.locks = locks;
        this.efforts = efforts;
        this.boards = boards;
        this.database = database;
    }

    @Scheduled(fixedDelayString = "${leaderboard.rebuild-check-every}")
    void ifLost() {
        try {
            if (!boards.built()) {
                tx.executeWithoutResult(_ -> rebuild());
            }
        } catch (Redis.Away e) {
            // said in the log by Redis; the next look is soon
        } catch (NestedRuntimeException e) {
            if (DatabaseErrors.unavailable(e)) {
                database.failed(e);
            } else if (!DatabaseErrors.tooSlow(e)) {                        // events are still being applied: the next look
                throw e;
            }
        }
    }

    private void rebuild() {
        locks.everything();
        if (boards.built()) {
            return;                                                         // another instance was first
        }
        var token = UUID.randomUUID().toString();
        boards.begin(token);
        long totals = efforts.totals(some -> boards.put(token, some));
        long days = totals < 0 ? -1
                : efforts.days(Board.today().minusDays(Board.DAYS_KEPT), some -> boards.put(token, some));
        if (days >= 0 && boards.end(token)) {
            log.info("leaderboards rebuilt from the efforts: {} places", totals + days);
        } else {
            log.info("Redis lost its memory while the leaderboards were rebuilt: again");
        }
    }
}
